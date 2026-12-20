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
  -> delayed theta/F0 history selection
  -> when root +0x1F71 is enabled:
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

## Deliberate non-claims / remaining work

- The transform uses \`S5MegpoidForwardRealFft\` as a portable reference kernel.
  This is not yet the embedded vendor \`FUN_180040630\` executor, aligned plan
  table, workspace lifecycle, or differential numeric parity.
- The per-state B620 complex spectrum is not automatically substituted for
  the delayed raw \`theta_ctr\`, the multipart output-head feature tensor, or
  the final VTB2 acoustic spectrum.
- The VTMG \`pre1/pre2/convN/condN/linear\` tensors and the generic nine-stage
  frame graph remain separate until an active renderer descriptor mapping is
  proven from native call/dataflow evidence.
- The complete note/phoneme-to-feature conditioning, live render-state
  controls, carrier-input production, multi-frame audio scheduling,
  sample-rate conversion, and end-to-end PCM/WAV parity remain open.

## Implementation and tests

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
