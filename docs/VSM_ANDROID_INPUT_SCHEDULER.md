# Android VSM input scheduler — step 7

## Scope

This step adds an app-owned event timeline from an existing VEA vocal track. It is deliberately not a serialization of Yamaha's private VSM event ABI.

The source of truth is VEA's current project model:

- Project tempo is constant BPM.
- The editor uses 480 ticks per quarter note.
- Clips have a one-based start bar.
- Notes contain start tick, duration, MIDI pitch, lyric and phoneme text.

## Recovered desktop boundary

The supplied desktop VSM static trace establishes the following for the 44.1 kHz render path:

- The render loop advances in blocks of 256 samples.
- Note, vibrato and MIDI-controller source objects are distinguished before the voice-engine call.
- Event frame positions are rounded with `floor(position + 0.5)`.
- Note and vibrato events are staged as 24-byte records containing process-local pointers to source objects.
- The 24-byte array is sorted before each block is dispatched.
- The VSM callback's 44.1 kHz output buffer is allocated as 512 bytes for 256 samples, but exact signedness and scale are not established by that observation alone.

Evidence: static decompilation of `FUN_18006eab0`, `FUN_18006f500`, `FUN_180071440`, `FUN_18006c6f0` and `FUN_18006e670` in the renderer-core artifact.

## Android implementation in this step

`VsmMidiInputScheduler` converts each note to an app-owned `VsmScheduledNote` and places the event in the 256-sample chunk containing its onset.

For each note it computes:

```text
clipStartTick = (clip.startBar - 1) * ticksPerBar
noteStartTick = clipStartTick + note.startTick
noteEndTick   = noteStartTick + note.lengthTick

sample(tick) = floor(
    tick * sampleRate * 60 / (BPM * ticksPerQuarter) + 0.5
)

durationSamples = sample(noteEndTick) - sample(noteStartTick)
chunkIndex      = sample(noteStartTick) / 256
frameOffset     = sample(noteStartTick) % 256
```

The schedule includes consecutive blocks through the last note end. Each block has a fixed render size (256 samples) and a separate valid-sample count so the final partial block can be zero-padded without losing the true project length.

Events at the same sample retain their source order. That is an explicit VEA-side deterministic rule, not a claim that it matches the desktop VSM comparator.

## Deliberate boundaries

This step does not:

- Recreate the desktop 24-byte record or copy pointer values.
- Claim the event helper's packed command bytes are phoneme IDs.
- Implement VSM's private virtual interface or call S5API.
- Generate vibrato/controller events; VEA's current project model does not yet store those event types.
- Convert lyric text to Yamaha phoneme codes.
- Interpret pitch points as a vendor pitch/expression stream.
- Render audio or claim PCM/WAV synthesis.

The next dependency is to recover the note payload fields and the custom lyric/phoneme command format sufficiently to define a portable phoneme request. Only after that should the Android G2P result be connected to the sequence-feature builder.

## VSM lyric-token preparation — step 8

The focused Ghidra report for the supplied VSM.dll confirms that
FUN_18006c6f0 reads the note lyric string from the VSM Note object at
+0xA8. The string uses the object's small-string storage convention
(inline for short strings, with a separate pointer when the capacity field
at +0xC0 exceeds the inline threshold). The helper scans the lyric text
in order and ends a token only on the ASCII space character (0x20).
Empty runs caused by leading, trailing, or repeated ASCII spaces are skipped.
Other characters, including tabs and non-ASCII text, remain part of a token.

Android now mirrors only this proven lexical boundary in
VsmLyricTokenizer. Every VsmScheduledNote exposes lyricTokens,
computed from its unchanged source lyric. This keeps the editor's original
lyric and phoneme text intact while making the observed token sequence
available to a later phoneme/command builder.

This is NOT the complete VSM note payload. The same native helper emits
additional note/sequence/part-dependent command bytes and consults
voice/database and expression objects. Their complete command grammar and
the receiver-side decoding are not yet established. In particular, the
observed command marker bytes must not be treated as phoneme IDs. The Android
implementation does not create the private pointer-bearing 24-byte records
and does not yet call the VSM/S5API render boundary.

## Portable note interval view

`VsmScheduledNote.interval` now exposes the scheduled sample range as
`VsmEventInterval(startSeconds, endSeconds)`. Both endpoints are derived
from the already-rounded sample positions and the active render sample rate;
they are not recomputed from ticks or BPM. At 44.1 kHz, for example, a note
at sample 88,200 with 22,050 samples of duration maps to `[2.0, 2.5]` seconds.

This is the app-owned temporal pair needed by the next feature-input stage.
It is intentionally not treated as a complete S5API 0x38-byte event row:
the five categorical key values following the interval are not yet mapped.

## Editor phoneme text versus renderer phone events

`VeaNote.phoneme` is currently an editor/display string generated by
`XsampaMapper`; it is not a sequence of already timed S5API phone events.
The mapper can return multiple phone-like tokens in one string (for example,
`k a`) and can use `.` as a syllable separator in English output. Its own
source comment explicitly describes it as a fallback rather than Yamaha
G2PA output.

The recovered S5API path expects one owned phone-label string per 0x38-byte
event row, together with that phone segment's start and end times. The
0x38 row has an MSVC string object at +0x10, not a five-value category key.
`FUN_180074a50` classifies that individual label into an internal category.

Therefore VEA must not pass the entire editor `phoneme` string to the
renderer as one phone label, nor split it and assign equal durations without
evidence. A correct bridge needs the language phonemizer's ordered phone
sequence and per-phone timing/alignment first. The current scheduler
preserves the original editor phoneme string and note interval unchanged.

## Native Note phoneme positions are not pitch automation

The additional VSM event-pitch-triple trace of `FUN_1801477f0` and the
Note-position helper trace establish a separate Note timing input:

- `FUN_180135590` materializes the effective phoneme-position view from the
  Note's original uint32 vector at `Note +0xD0..+0xD8`, applying sparse
  indexed replacements from the tree rooted at `Note +0xE8` only when the
  associated MIDI-part / manager edit-state predicate allows it.
- `FUN_1801356b0` reads one effective position by index, preserving the same
  edit-eligibility rule. The stored values are note-relative uint32 tick
  offsets. The caller adds the Note position field at `+0x2C` before
  converting the resulting absolute sequence coordinates through the tempo
  map and the 44.1 kHz / 256-sample frame grid.
- The alternate caller passes the Note's integer at `+0x34` to
  `FUN_1801454a0`. That helper uses it as the MIDI-pitch baseline in
  `(pitch - 0x45) * 100` cents. It is not a per-frame pitch curve.
- `FUN_1801477f0` samples two per-frame values from a separate provider
  while constructing the inputs to the three-lane pitch-triple builder.
  The provider's concrete source type and its relationship to the editor's
  `VeaNote.pitchPoints` are not established by this trace.

Accordingly, `VsmNotePhonemePositionSnapshot` represents phone/phoneme
boundary offsets, while `VsmScheduledPitchPoint` represents VEA's own
note-relative cents control points. They must not be substituted for one
another, nor should a position index be assumed to equal a phone-token index.
The remaining pitch-automation task is to trace the producer of the
alternate caller's per-frame provider values and establish whether those
values correspond to the VEA pitch-point stream before implementing an
interpolator or attaching them to the Megpoid frame-state pitch lane.

Evidence: static Ghidra decompilation of VSM.dll functions
`FUN_1801477f0`, `FUN_180135590`, `FUN_1801356b0` and
`FUN_1801454a0`. No vendor code was executed; no native numeric parity or
audio output is claimed.


## Native Note-local frame-curve value snapshot

The focused `FUN_180147F00` trace shows a second Note-owned vector at
`Note +0xF8..+0x100`. `FUN_180148610` reads it as consecutive eight-byte
records: the low DWORD is consumed as a signed note-relative tick offset,
and the high DWORD is copied as a float32 value into a frame-expanded vector.
The caller adds that per-Note float to the Note's MIDI-pitch baseline,
`(Note[+0x34] * 100) - 6900`, together with a separate frame vector built
from parameter selectors 2 and 4 by `FUN_18007B7C0`.

Android now has `VsmNoteFrameCurveSnapshot`, a lossless owned snapshot of
those packed eight-byte records. Tests cover signed tick offsets, raw float
sentinel/NaN payload preservation, defensive copies and truncated input.

The public API trace now identifies the vector as **DirectPitches**.
`VIS_VSM_WIVSMNote_setDirectPitch(note, tick, value)` passes a signed
32-bit note-relative tick and a float32 cents value to the Note update path.
That path keeps the vector sorted by tick, updates an existing point at the
same tick, and validates values in the range `[-12800, 12800]` cents
(`-FLT_MAX` is accepted as the native missing-value sentinel).

`VsmNoteFrameCurveSnapshot.fromScheduledPitchPoints()` now performs the
verified data conversion: VEA's integer `PitchPoint.cents` is converted
exactly to float32, while the note-relative tick is copied unchanged. Tests
cover the record layout, ordering and native value bounds. This closes the
editor-point-to-DirectPitches **record** mapping; it does not yet run the
native tick-to-frame expansion or connect the resulting curve to the VTB2
spectral/PCM path. The complete frame-index calculation still needs its
tempo-origin and half-second render-offset contract confirmed.


### DirectPitches API identity

The memory-displacement inventory found three named public Note API functions
touching this exact vector:

- `VIS_VSM_WIVSMNote_numDirectPitches` reads the begin/end pair at
  `Note +0xF8/+0x100` to report the point count.
- `VIS_VSM_WIVSMNote_directPitchData` returns the vector's data view.
- `VIS_VSM_WIVSMNote_clearOutsideDirectPitches` operates on the same pair.

This confirms the vendor's API name for the vector: **DirectPitches**. The
frame consumer additionally shows each record as a signed tick offset plus
a float32 additive value used alongside the Note's MIDI-pitch cents base.
The Kotlin snapshot therefore represents the correct native data member,
but it does not yet prove that VEA's integer `PitchPoint.cents` values can
be copied without conversion or that its current editing semantics match
the vendor setter/update path. The next trace targets the public getter and
range-clear methods plus the Note-side write path.


### Native DirectPitches frame coordinate

The new `VsmNoteDirectPitchFrameIndexBuilder` ports the coordinate expression
visible in `FUN_180147F00` and `FUN_180148610`:

```text
elapsed = timeBetween(frameOriginTick,
                      frameOriginTick + notePositionTick + directPitchTick)

samplePosition = floor((elapsed + 0.5 seconds) * 44100 + 0.5)
frameIndex = llround(samplePosition / 256)
```

The two rounding stages are kept separate. The 0.5-second render lead-in,
44.1 kHz sample rate and 256-sample frame stride are taken from the caller's
initialized locals; the fill value at `DAT_180358BB4` is confirmed as
`0xFF7FFFFF` (`-Float.MAX_VALUE`). The DirectPitches snapshot now exposes
`expandNoteToFrames()`, which applies this timebase and then performs the
native piecewise-constant frame expansion. A frame-origin tick remains an
explicit input so the same code can serve a full-sequence render and a
region-render window without silently assuming both origins are zero.

The mapping is tested against the default 120 BPM tempo, a tempo change,
negative-time rounding and a nonzero origin. These are Kotlin reference tests;
native numeric parity still requires authorized captured output vectors.


## Separate provider pitch-contribution frame lane

The event-pitch-triple report decompiles `FUN_18007B7C0`, called by
`FUN_180147F00`. It builds a frame-indexed contribution from two separate
provider selectors:

- Selector 2: an integer default plus ordered time/value entries. The native
  helper converts the integer values to float and expands them piecewise
  across the render frame window.
- Selector 4: a second integer default and time/value sequence. Each value
  is normalized asymmetrically: nonnegative values are divided by 8191;
  negative values are multiplied by 0.00012207031.
- The two expanded tracks are combined as
  `selector2 * selector4 * 100`.

The result is then added to the Note's cents baseline alongside the
Note-local DirectPitches value in `FUN_180147F00`. This proves that the
provider contribution is a separate frame lane, not another view of the
Note's DirectPitches vector. The provider's UI/property name and the mapping
from VEA's editor `PitchPoint` objects to selector 2/4 remain unproven.

Android now has `VsmProviderFrameParameterCurveSnapshot` and
`VsmProviderPitchContributionFrameBuilder`. They preserve the provider
entry order, expand each selector independently with the recovered tempo /
44.1 kHz / 256-sample frame coordinate, and expose the combined cents lane.
Tests cover the two selector schedules, the asymmetric normalization,
negative-time boundaries and snapshot ownership.

This closes the portable *value-expansion contract* for the recovered
selector pair only. It does not yet resolve the native provider object's
concrete type or its editor-side source, and it does not connect this lane
to a live VSM provider, the Megpoid sequence-feature matrix or PCM output.

Evidence: static Ghidra decompilation of `FUN_18007B7C0` and its callsite
at `FUN_18014809D` within `FUN_180147F00`. No vendor code was executed;
numeric parity still requires authorized captured vectors.


### Provider tick origin in selector frame mapping

The `FUN_18007B7C0` callsite in `FUN_180147F00` constructs a three-field
time descriptor. Its first qword is the tempo-map pointer, its following
32-bit integer is the tick origin, and its final double is the 0.5-second
render lead-in. The helper obtains each provider entry's relative tick and
calls the native time integrator as:

```text
elapsed = secondsBetween(timeOriginTick, timeOriginTick + entryTickOffset)
```

There is only one tick-origin value in this provider path. It must not be
added to a second independent frame-origin tick. The note-local
DirectPitches path has its own additional Note-position coordinate and is
kept separate.

`VsmProviderPitchContributionFrameBuilder.build()` now accepts the
provider path's single `timeOriginTick`. A 480-tick origin therefore maps
the first (zero-offset) boundary to the 0.5-second lead-in frame 86, and a
second boundary at +480 ticks to frame 172 at 120 BPM. This corrects the
earlier two-tick formulation, which would have double-counted a nonzero
origin. The frame rounding still uses the shared 44.1 kHz / 256-sample
conversion and preserves the native piecewise-constant entry order.

### Note-local and provider pitch contribution join

The continuation of `FUN_180147F00` shows how these independent inputs are
consumed together for each frame:

1. `FUN_180148610` expands the Note's DirectPitches curve over the active
   frame window.
2. `FUN_18007B7C0` builds the separate selector-2/selector-4 contribution
   track.
3. For each frame, if the DirectPitches value is the native
   `-Float.MAX_VALUE` sentinel, the destination pitch fields remain sentinel.
   Otherwise the composed cents value is:

   ```text
   pitchCents =
       (noteMidiPitch * 100 - 6900)
       + directPitchCents
       + providerSelectorContributionCents
   ```

   The native code stores the direct-pitch value separately at output
   `+0x08`, and stores the composed cents result at `+0x0C` and `+0x10`.

This proves the selector pair is an additive contribution to the Note's
native pitch frame, not a replacement for DirectPitches. The sentinel gate
also matters: a valid provider contribution alone does not make a frame
valid when the Note-local DirectPitches sample is missing.

The Android code currently reconstructs and tests the two curve expansions
as separate owned snapshots. The final frame-window join with the Note MIDI
baseline and DirectPitches sentinel semantics remains a distinct next step;
the provider object still has not been matched to an editor-side property.


Android now has a separate `VsmComposedNotePitchFrameBuilder` for this
last value-only join. It accepts a Note-local DirectPitches frame window,
the global window start index, the Note MIDI pitch, and a provider
contribution track with an explicit global origin (zero by default for a
full track). It reproduces the sentinel gate, samples the provider track by
absolute frame index (zero contribution outside its bounds), and returns
the three recovered output values as owned arrays.

Tests cover the cents baseline, additive order, sentinel propagation,
nonzero frame-window origin, provider-array bounds, negative global frames,
and defensive copies. This closes the **portable arithmetic composition**
for this Note path. It is not yet connected to the native provider object's
live data or the Megpoid model execution graph.


### Concrete provider-class candidate: Vsq::CVSMixer

The focused Ghidra owner report now resolves the MSVC Complete Object
Locator for vtable `0x1802E0B08` correctly. Its TypeDescriptor is
`.?AVCVSMixer@Vsq@@`, i.e. `Vsq::CVSMixer`. The relevant vtable slots
are:

| Vtable offset | Implementation |
|---:|---|
| `+0x158` | `FUN_18017F3E0` |
| `+0x168` | `FUN_180176200` |
| `+0x188` | `VIS_VSM_WIVSMPanpot_defaultValue` |

Those are the same three virtual slots used by `FUN_18007B7C0` to obtain
the count, indexed entry and default value for selectors 2 and 4.
`FUN_180172190` also contains a factory branch `case 0x1F` that allocates
a 0x40-byte object, assigns `Vsq::CVSMixer::vftable`, initializes it via
`FUN_18019AB70`, and inserts the resulting subobject into its owner.
`FUN_1801712A0` independently constructs the same class.

This is a strong concrete class candidate for the selector provider
interface, but it does **not yet prove** that the exact pointer read from
`FUN_18012CAB0(param_1 + 0x90)` is one of those instances. The first
owner-search pass scanned beyond realistic vtable bounds and produced
false matches in neighboring read-only data; those hits are not used as
evidence. The next static trace restricts the vtable scan and records all
references to `FUN_18012CAB0` before deciding whether the +0x90 field
can be tied directly to a `CVSMixer` constructor path.

The `Panpot_defaultValue` symbol name is retained as the recovered
implementation symbol only. It is not treated as proof of a Panpot UI
property or of the meaning of selectors 2 and 4.


### CVSMixer backing object and track-property insertion

The expanded constructor trace adds three concrete implementation details:

- `FUN_18019AB70` places a `CVSVsqObject` at the `CVSMixer` object's
  `+0x10` field. The nested object stores the owning integer supplied by
  the factory and the type/object identifier `0x1F`.
- The `CVSMixer` vtable wrappers forward selected operations into that
  nested `CVSVsqObject`. In particular, `FUN_180176200` dispatches through
  the nested object's `+0x40` slot, while `FUN_18017F3E0` reads the
  mixer-owned member at `+0x10` and appends its address to an output
  vector.
- The property factory allocates the 0x40-byte `CVSMixer`, initializes it,
  then calls `FUN_180175DC0` to insert the returned interface pointer into
  an ordered tree using the factory's integer key. The factory has this
  behavior in both `FUN_180172190` (case `0x1F`) and
  `FUN_1801712A0`.

Together with the previously recovered vtable at `0x1802E0B08`, whose
RTTI is `Vsq::CVSMixer`, this explains how a track/property owner can retain
a mixer object that exposes the generic selector interface used by
`FUN_18007B7C0`.

It still does **not** establish that the exact pointer read from
`FUN_18012CAB0(param_1 + 0x90)` is this `CVSMixer` interface instance.
The bounded vtable scan found no ordinary vtable containing
`FUN_18012CAB0`; its current references are data references at
`0x180363868` and `0x18042AB54`, with no direct call references
recovered. A follow-up is inspecting the pointer-table neighborhoods around
those data references and the enclosing registration/dispatch owner.


### Distinguishing the callback data reference from PE unwind metadata

The pointer-neighborhood dump clarified the two data references to
`FUN_18012CAB0`:

- `0x18042AB54` lies in the PE `.pdata` block. Its qword is
  `0x0012cb7b0012cab0`, which splits into the function RVA
  `0x0012cab0` and end RVA `0x0012cb7b`. This is a Windows
  `RUNTIME_FUNCTION` range record, not a provider pointer or callback
  registration.
- `0x180363868` lies in `.rdata` and contains the full code pointer
  `0x18012CAB0`. Its neighboring qwords also contain function pointers
  to `FUN_180129130`, `FUN_180129470`, `FUN_1801291A0`,
  `FUN_180129290`, and other nearby VSM helpers. This is a function-pointer
  table candidate, but no direct references to the array's individual
  slots have been recovered.
- A separate MSVC Complete Object Locator is present at
  `0x1803638E0`, immediately before a different vftable beginning at
  `0x1803638E8`. The pointer table entry for `FUN_18012CAB0` is
  `0x80` bytes before that COL, so it must not be folded into that
  neighboring vtable.

Consequently, the `.pdata` reference is discarded as unwind metadata;
the remaining `.rdata` function-pointer table is the real dispatch
candidate. The containing symbol/table owner and its indexed consumer
still need to be identified before claiming that it selects the
`FUN_18012CAB0` callback or its `+0x90` provider.

### Follow-up: callback-table ownership remains unresolved

A second Ghidra pass (workflow run
[50246257604](https://github.com/Kmj130830/VEA/actions/runs/50246257604),
commit `a313412336ddbd7a285393d3e40d2971d0e54a89`) narrows the earlier
callback-table hypothesis but does not identify its owner:

- Candidate starts `0x180363820` through `0x180363860` were checked
  at eight-byte intervals. The qword immediately before each candidate
  does not decode as an MSVC x64 Complete Object Locator; each candidate
  therefore lacks the expected RTTI-backed-vftable evidence.
- The 24 contiguous code-pointer entries from `0x180363820` through
  `0x1803638D8` are confirmed as raw data. Entry
  `0x180363868` contains `FUN_18012CAB0` (offset `+0x48` from
  the first listed entry). The neighborhood-reference report recovers no
  references to these 24 slot addresses. This does not prove that the
  block is unused, but it leaves the proposed indexed-dispatch consumer
  unlocated.
- The adjacent COL at `0x1803638E0` belongs to a separate vftable
  beginning at `0x1803638E8`, whose RTTI is
  `std::_Ref_count_obj2<Yamaha::VOCALOID::VSM::VMidiController>`.
  Its recovered references are from `FUN_180126840` and
  `FUN_180130520`; this is a distinct MidiController shared-object
  lifetime path and must not be merged with the preceding 24-entry block.
- The symbol scan still finds no symbol containing `CVSVsqObject`, and
  the bounded named-vftable scan finds no named vftable containing
  `FUN_18012CAB0`.

The current safe interpretation is therefore: `0x180363820..0x1803638D8`
is an unidentified contiguous function-pointer block, not a proven
MSVC RTTI vftable. The concrete `Vsq::CVSMixer` selector-provider
candidate remains supported by its own RTTI, constructor and virtual-slot
evidence, but it is still **not proven** to be the object read from
`param_1 + 0x90` in `FUN_18012CAB0`.

The next useful native-analysis step is to inspect the adjacent callback
implementations and search for the code that establishes or indexes this
block. Repeating the CVSVsqObject name-based vftable scan is not useful
unless new symbols or constructor references are first recovered.

### Shared +0x90 field lifecycle in the adjacent VSM methods

The expanded boundary probe was produced by workflow run
[50247417908](https://github.com/Kmj130830/VEA/actions/runs/50247417908)
at commit `61f5c8267db6abc278fdc15326609b23db09f6e4`. It checks the
eight-byte-aligned candidate starts from `0x1803637F8` through
`0x180363860`. For every candidate in that range, the preceding qword
points into executable code and its first dword is not the MSVC x64 COL
signature `1`. The pointer at `0x180363818` is itself
`FUN_180128B50`; the run continues through the known
`FUN_18012CAB0` entry at `0x180363868` and ends at least at
`0x1803638D8`. This excludes the previously overlooked
`0x180363810` COL hypothesis. It does not, by itself, distinguish a
manually maintained dispatch array from a vtable without RTTI.

The adjacent method bodies now show a common object-field lifecycle:

- `FUN_18012C7A0` calls
  `FUN_1801472A0(param_1 + 0x90, ...)` on multiple paths after
  resolving a candidate provider object.
- `FUN_18012CB80` first checks
  `FUN_180147400(param_1 + 0x90)`, then continues its state update.
- `FUN_18012CAB0` passes the qword stored at `param_1 + 0x90`
  directly into `FUN_180147F00`, which in turn passes it to
  `FUN_18007B7C0` as the selector provider.

This establishes that the `+0x90` slot is not an isolated callsite
artifact: neighboring methods on the same apparent object coordinate its
assignment/validation and render-time use. The helper bodies and their full
caller lists are the next trace target. Until that trace identifies the
dynamic object stored in the slot, `Vsq::CVSMixer` remains an interface
implementation candidate rather than a proven instance type.

The adjacent RTTI-bearing table at `0x1803638E8` is separately identified
as `std::_Ref_count_obj2<Yamaha::VOCALOID::VSM::VMidiController>`.
Its references from `FUN_180126840` and `FUN_180130520` belong to the
MidiController shared-object path and are not evidence for the selector
provider slot.

### Provider context object layout: CVSMixer direct-instance hypothesis weakened

The completed helper-focused Ghidra pass is available as workflow run
[50248166237](https://github.com/Kmj130830/VEA/actions/runs/50248166237),
commit `2bc155ffdc46091a46441c97b8c84331bdb8a1e1`. Its decompilation
clarifies the context layout passed to the two helpers:

- `FUN_1801472A0` receives the address of the provider-context block at
  outer-object `+0x90`. It replaces shared references in context
  `+0x08` and `+0x10`, then reads the object pointer in context `+0x00).
- It obtains the member at that pointed-to object's `+0x20) and
  dynamically casts it from `Yamaha::VOCALOID::VSM::ISequence` to
  `Yamaha::VOCALOID::VSM::Sequence`. A failed cast returns without
  preparing the cache.
- On success, it reads integer fields at provider-object `+0x38) and
  `+0x78), uses the concrete Sequence's data at `+0xE8), and builds
  three cached vector descriptors. Those vectors are written at context
  offsets `+0xA0), `+0xA8), and `+0xB0), which are outer-object
  offsets `+0x130), `+0x138), and `+0x140). The initialized flag
  at context `+0xB8) is outer-object `+0x148).
- `FUN_180147400` is the companion refresh/validation path. It clears
  a held reference, reads the same provider object's Sequence member,
  and queries the `.score` property before updating its cached state.
  `FUN_18012CB80` stops when this helper reports failure.

This exposes an important size mismatch in the earlier `CVSMixer`
candidate. The proven `Vsq::CVSMixer` factory allocates exactly `0x40`
bytes (`FUN_1801712A0`) and initializes its nested
`CVSVsqObject` at `+0x10` (`FUN_18019AB70`). The provider-object
path above reads through `+0x78`. Therefore the known standalone
`CVSMixer` allocation cannot simply be asserted to be the same complete
object stored in context `+0x00`. Its matching selector vtable slots
remain evidence for a compatible interface shape only. A larger derived
object, an embedded/base subobject, or a different provider implementation
has not yet been identified; none is claimed as fact.

The selector-provider pointer passed to `FUN_18007B7C0) is still exactly
the qword stored at outer-object `+0x90). The next investigation follows
the factories and sequence helpers used by `FUN_18012C7A0` and
`FUN_1801472A0` to identify the concrete object behind that qword,
rather than extending the `CVSMixer` assumption.

### CVSMixer slot-signature mismatch with the selector dispatch

The slot-address coincidence is weaker than it first appeared. In
`FUN_18007B7C0`, the provider calls have these argument shapes:

- `+0x158(this, &selector)`
- `+0x168(this, &selector, &entryIndex)`
- `+0x188(this, &selector)`

The known `Vsq::CVSMixer` implementation at
`0x1802E0B08` resolves those slots to
`FUN_18017F3E0`, `FUN_180176200`, and
`VIS_VSM_WIVSMPanpot_defaultValue`. The first implementation treats its
second argument as a vector-like begin/end/capacity object and appends the
nested `CVSVsqObject` pointer; the second forwards only `this` to the
nested object's `+0x40` method. Those observed argument uses do not match
the selector/count and selector/index call shapes above. The default-value
slot alone is not enough to establish interface identity.

Combined with the 0x40-byte constructor allocation versus the helper's
provider-object access through `+0x78`, this means `CVSMixer` is no longer
treated as a concrete selector-provider candidate for the
`param_1 + 0x90` field. It remains a useful comparison for the property
tree's nested `CVSVsqObject` wrapper, but the actual provider's vtable and
dynamic type are still unresolved.

### Method-table candidate belongs to the outer callback object

The 25-entry pointer run at `0x180363818..0x1803638D8` contains
more than the render callback. Several entries share the same large
`this)-object layout:

- `FUN_180128B50` uses the lock and shared object at
  outer-object `+0x380) / `+0x378`.
- `FUN_18012CF10` reads outer-object `+0xA0`.
- `FUN_18012C7A0`, `FUN_18012CAB0`, `FUN_18012CB80), and
  `FUN_18012CDC0` update, render from, validate, and clear the provider
  context at `+0x90).
- `FUN_18012D110` uses the same `this) pointer's sequence member at
  `+0x20), tick value at `+0x38), and event-vector storage around
  `+0x7C0).

This common field layout makes the pointer run a strong **outer-object
method-table candidate**. The provider pointer at `+0x90) is a nested
field within that object, not the table's `this) pointer. The absence of
an MSVC COL and the lack of recovered references to the table start still
prevent assigning a normal RTTI-backed C++ class name or proving how the
table is installed.

### ScoreElement construction paths feeding the provider context

The next helper trace identified a concrete object family feeding the
`+0x90` context, although its selector vtable is still pending:

- `FUN_180012DA0` opens the supplied wide-character path in binary mode,
  parses the file, allocates an MSVC
  `std::_Ref_count_obj2<Yamaha::VOCALOID::VSM::ScoreElement>`
  control/object block, initializes the in-place ScoreElement through
  `FUN_1800129C0), then passes it through `FUN_180014750` and returns
  the resulting shared reference.
- `FUN_180014E30` builds the same
  `std::_Ref_count_obj2<...::ScoreElement>` object family from an
  existing collection and uses `FUN_180014690` to obtain the returned
  reference.
- Both factory helpers are called from `FUN_18012C7A0` paths that update
  the provider context at outer-object `+0x90`. The helper
  `FUN_1801472A0` then treats the context's first qword as an object with
  an `ISequence*` member at `+0x20), plus timing/state fields at
  `+0x38) and `+0x78).

This makes `Yamaha::VOCALOID::VSM::ScoreElement` the strongest current
**source-object candidate** for the provider context. It is not yet
confirmed as the exact object passed to `FUN_18007B7C0): the remaining
test is whether its RTTI/vftable and virtual methods match the selector
call contract (`+0x158), `+0x168), and `+0x188)). The next
Ghidra pass adds the missing factory helpers and searches both the
ScoreElement symbols and its named vftable slots before any runtime
integration is attempted.

### Correction: ScoreElement is cached score data, not the provider object

The expanded helper report from workflow run
[50328983954](https://github.com/Kmj130830/VEA/actions/runs/50328983954),
commit `33c8b9fe4db949e027d33b9aaafdb06d4d012520`, resolves an important
ambiguity in the `+0x90) context layout. The earlier heading that called
`ScoreElement` a provider source-object candidate was too broad and is
superseded by this clarification.

The context at outer-object `+0x90) is a three-qword structure for the
relevant fields:

| Context offset | Verified use |
|---:|---|
| `+0x00` | Existing provider/root object pointer; used by `FUN_1801472A0` to read its Sequence interface at object `+0x20`, and scalar fields at `+0x38` and `+0x78`. |
| `+0x08` | Shared pointer supplied by `FUN_18012C7A0`; a ScoreList produced from file data or an existing score collection. |
| `+0x10` | Secondary/cached ScoreList built by `FUN_180014E30` from the object at context `+0x08`. |

The file path helper `FUN_180012DA0` constructs one or more
`std::_Ref_count_obj2<Yamaha::VOCALOID::VSM::ScoreElement>` items,
then `FUN_180014750` wraps their shared references in a
`Yamaha::VOCALOID::VSM::ScoreList`. `FUN_180014E30` likewise builds
a ScoreList from the existing list's items, and returns a shared reference
to that list. In `FUN_1801472A0), the passed-in shared pointer is stored
at context `+0x08`, and the newly built ScoreList at context `+0x10`.

Crucially, `FUN_1801472A0` does **not** assign context `+0x00).
It dereferences the pre-existing object there and obtains its
`ISequence*` member at object `+0x20), dynamic-casts it to
`Yamaha::VOCALOID::VSM::Sequence`, then queries its score data.
Thus the ScoreElement/ScoreList factories explain the data/cache inputs
that accompany provider updates; they do not identify the selector-provider
object passed to `FUN_18007B7C0).

The actual dynamic type and constructor path for context `+0x00) remain
unresolved. The next trace must follow where that first qword is initialized
or replaced, separately from the ScoreList lifecycle at `+0x08/+0x10).
