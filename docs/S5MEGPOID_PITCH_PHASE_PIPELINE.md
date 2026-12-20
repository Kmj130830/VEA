# Megpoid pitch-to-phase pipeline boundary

Date: 2026-12-20

## Purpose

This note records the Android composition of the recovered VSM pitch-control
path and the optional S5API per-state phase transform. It is a stateful
sub-path, not a claim that the VTMG named-layer graph, generic frame graph,
and VTB2 acoustic output head have been unified.

## Connected frame order

\`\`\`text
VSM-composed Note pitch cents
  -> native pitch clamp and cents-to-F0 conversion
  -> excitation provider hop
  -> raw phase-track generation from current/previous F0
  -> midpoint phase sample + current F0
  -> delayed theta/F0 history selection
       -> selected theta_ctr + delayed F0
       -> typed VTB2 multipart modulation table
       -> active multipart output-head accumulation
  -> separately, when root +0x1F71 is enabled:
       FUN_18012B310 / FUN_18012B620 per-state phase transform
         -> phase history append and lag/reference selection
         -> direct or recursive interpolation
         -> portable radix-2 forward real FFT reference
         -> one-sided complex-bin copy and odd-bin sign-bit inversion
\`\`\`

The \`S5MegpoidNativePitchPhasePipelineSession\` passes the same frame F0 and
raw phase track from the pitch-control result into the per-state transform.
It also validates the transform's next history-window coordinates before
advancing excitation, pitch, or raw-phase state.

The ordinary multipart theta_ctr is a different branch. Native reads the
midpoint sample from the accumulated raw phase track, stores it with current
F0 in the +0xCD6 two-float ring, then selects delayed theta/F0 using
+0x1F71 and +0xDB2. That selected pair is now accepted directly by
S5MegpoidRuntimeOptionsDescriptor.buildMultipartOutputModulation() and
the typed processExplicitPhoneScheduleToPcmWithPitchControls(...,
delayedThetaAndF0, ...) entry point. The same pair can therefore reach the
VTB2 multipart output rotation without reconstructing or re-pairing scalar
controls at the call site.

## Native phase-track branch activation

The latest `FUN_1800c7ad0` decompilation confirms that midpoint theta and
the `+0xCD6` theta/F0 ring are updated only inside the native phase-track
branch. That branch is enabled when at least one of root
`+0x1F70`, `+0x1F71`, `+0x1F72`, or `+0x1F73` is set. When all four
are clear, native sets the current `theta_ctr` to zero and skips the history
ring write/read; the F0 supplied to the output-head controls remains the
current frame F0.

VEA now represents this branch with the explicit
`phaseTrackingEnabled` input. When false,
`S5MegpoidNativePitchControlSession` calls
`S5MegpoidThetaCenterHistoryBuffer.selectWithoutHistory()`: it returns
zero theta and the current F0 with slot indices `-1`, and leaves the
history cursor and stored samples untouched. The invalid combination
`phaseTrackingEnabled=false` with native `+0x1F71=true` is rejected
before excitation or phase state advances, because `+0x1F71` itself is
one of the native phase-track enabling flags.

## VTB2-owned phase activation flags

The native getters and the `FUN_1800ced10` loader establish four optional
Boolean properties:

| Render-root flag | Getter | VTB2 property key |
|---|---|---|
| `+0x1F70` | `FUN_1800e1b30` | `1247491464f492d142b7aeaa80c7ebfd` |
| `+0x1F71` | `FUN_1800e1eb0` | `89038020428b070263e97c4b32a31802` |
| `+0x1F72` | `FUN_1800e1430` | `fcbda322fb38876e524733be357e40d6` |
| `+0x1F73` | `FUN_1800e15f0` | `3e062bf7cd9076f3c5f98468e722d6e9` |

Missing properties resolve to false. Native rejects `+0x1F72=true` with
`+0x1F73=false` using `E101B`. VEA now loads the four values into
`S5MegpoidRuntimeOptionsDescriptor`, exposes their OR as
`phaseTrackPathEnabled`, and builds
`S5MegpoidNativePhaseTrackActivationFlags`. The normal runtime session
factory passes those flags into the stateful pitch/phase session. Callers can
now use the model-bound `processFrame(pitchCents, phaseOverrideFlagAtDb2,
phaseTransformSelector)` overload, so the combined gate and +0x1F71 dispatch
mode are not independently guessed at the call site.

The older explicit-flag API remains available for trace/testing use, but a
runtime-bound session rejects values that contradict its loaded VTB2 flags
before any excitation, raw-phase, or B620 state is advanced.

## Render-state gate

The render-root byte \`+0x1F71\` controls both the one-frame-newer theta
selection in \`S5MegpoidThetaCenterHistoryBuffer\` and whether the native caller
dispatches \`FUN_18012B310\` when its per-state object is present. The composite
session therefore bypasses B620 when \`+0x1F71\` is false. The flag is fixed for
one utterance; changing it mid-session is rejected rather than combining
incompatible state histories.

The separate \`+0xDB2\` flag affects the theta/F0 history selection rule. It is
not used as a replacement for the \`+0x1F71\` B620 dispatch gate.

## Model/runtime factory

\`PreparedMegpoidRuntime.createNativeMegpoidPitchPhasePipelineSession()\` builds
the pitch-control state from the loaded voicebank and takes the remaining
render-state phase configuration explicitly. Before allocating state, it
requires:

- phase frame hop = VTB2 \`param[3]\`;
- phase FFT length = the selected Megpoid spectrum FFT size;
- phase frequency geometry = VTB2 \`param[4]\`;
- theta history delay remains a caller-provided render-root value.

The phase-transform constructor controls that are not yet mapped to a stable
editor input remain explicit in
\`S5MegpoidNativePhaseTransformStateConfiguration\`.

## Native FFT staged complex execution

Ghidra run `50623375780` generated the focused executor trace
(`S5API_FFT_STAGE_TRACE.md`, artifact `17365131349`). It includes the
decompilation of `FUN_1800800C0`, `FUN_180081080`, and the four 16/32-point
and radix-eight stage kernels.

The port now includes:
- `S5MegpoidNativeFftAlternateSixteenFloatButterfly`: `FUN_18007DDC0`.
- `S5MegpoidNativeFftSixteenFloatStageKernel`: direct stage-order
  `FUN_18007DB00`, kept separate from direction-specific final reordering.
- `S5MegpoidNativeFft256StageExecutor`: all 20 calls in one 256-Float
  `FUN_1800800C0` stage, with both native `param2` branches.
- `S5MegpoidNativeFft1024OuterStageExecutor`: the eight calls in
  `FUN_180081080`, containing four 256-point stage schedules with mode order
  `[1, 1, 0, 1]`.

Both executors preflight the entire workspace and coefficient requirements
before the first mutation. This is a staged complex-workspace implementation,
not yet a complete real FFT. The `FUN_180082A30` direction-specific real /
complex preconditioning and recombination, `FUN_18007D700` /
`FUN_18007FCA0` input/output ordering, aligned native plan allocation and
ownership, and differential parity against native output remain outstanding.
The B620 phase session therefore continues to use the portable
`S5MegpoidForwardRealFft` reference until those boundaries are completed.

## Deliberate non-claims / remaining work

- The transform uses `S5MegpoidForwardRealFft` as a portable reference kernel.
  This is not yet the embedded vendor `FUN_180040630` executor, aligned plan
  table, workspace lifecycle, or differential numeric parity.
- The B620 one-sided complex spectrum is separate from scalar `theta_ctr`.
  Its complete downstream consumer path and native FFT numeric parity remain
  open; it is not assumed to be the multipart rotation input or final acoustic
  spectrum.
- The VTMG `pre1/pre2/convN/condN/linear` tensors and the generic nine-stage
  frame graph remain separate until an active renderer descriptor mapping is
  proven from native call/dataflow evidence.
- The complete note/phoneme-to-feature conditioning, live render-state
  controls, carrier-input production, multi-frame audio scheduling,
  sample-rate conversion, and end-to-end PCM/WAV parity remain open.

## Implementation and tests
- `S5MegpoidModelOperatorPreparation.processExplicitPhoneScheduleToPcmWithPitchPhaseFrame()`: accepts the complete frame result and routes its selected delayed theta/F0 pair into VTB2 multipart modulation while retaining the optional B620 spectrum as a separate value.


- \`S5MegpoidNativePitchControlSession\`: same-frame F0 fan-out to excitation
  and raw phase, plus delayed theta/F0 history.
- \`S5MegpoidNativePerStatePhaseTransformSession\`: phase history, lagged
  differences, direct/recursive interpolation, reference FFT and spectrum
  handoff.
- \`S5MegpoidNativePitchPhasePipelineSession\`: conditional frame composition
  under the native +0x1F71 gate, matching frame-hop validation and coordinated
  reset.
- \`S5MegpoidNativePitchPhasePipelineSessionTest\`: verifies F0/raw-phase
  handoff, frame-hop rejection, gate bypass, and coordinated reset.
