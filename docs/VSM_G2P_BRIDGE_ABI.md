# VSM / G2PA phoneme-generation bridge

Date: 2026-12-05

## Purpose and safety boundary

This note records the public VSM phoneme-service and G2PA manager interfaces
recovered from the supplied Windows x64 modules. All observations are from
static Ghidra decompilation. No VSM, G2PAManager, or language-specific G2PA
DLL code was executed.

The current Android editor's `VeaNote.phoneme` value is a display/editing
string, often produced by the app-side X-SAMPA fallback. It is not the
vendor G2PA result and must not be treated as a set of timed renderer phones.

## VSM-side service interface

The VSM module exposes a SequenceManager getter:

- `VIS_VSM_WIVSMSequenceManager_phonemeService` checks the
  `Yamaha::VOCALOID::VSM::SequenceManager` RTTI type and calls its
  interface vtable at `+0xA8` to return the phoneme-service object.

The exported PhonemeService wrappers dispatch through that returned
interface object's vtable. The recovered method offsets are:

| VSM export | Interface vtable offset | Observation |
|---|---:|---|
| `setG2PAManager` | `+0x08` | attach a G2PA manager |
| `setLyricsAndPhonemesByLangID` | `+0x50` | language-specific lyric/phoneme operation |
| `setPhonemesByLangID` | `+0x60` | language-specific phoneme operation |
| `setSyllableSegArrayByLangID` | `+0x70` | language-specific syllable-segment operation |

### RTTI-resolved concrete PhonemeService

The VSM.dll RTTI/type-descriptor records resolve a concrete class named
`Yamaha::VOCALOID::VSM::PhonemeService`, with its vftable at
`0x18035A6C0`. The VSM `CandidateSyllableArray` class has a separate
vftable at `0x18035A620`. These addresses were recovered from the
MSVC complete-object-locator records and cross-checked against the
decorated type names in VSM.dll; they are not guessed from exported
symbol-name strings.

The relevant PhonemeService virtual targets are:

| Interface method | Vtable offset | Concrete target |
|---|---:|---:|
| `setG2PAManager` | `+0x08` | `FUN_180032980` |
| `setLangPriority` | `+0x18` | `FUN_180032AB0` |
| `setLyricsAndPhonemesByAutoPriority` | `+0x40` | `FUN_180032C00` |
| `setLyricsAndPhonemesByLangID` | `+0x50` | `FUN_1800340E0` |
| `setPhonemesByLangID` | `+0x60` | `FUN_1800342D0` |
| `setSyllableSegArrayByLangID` | `+0x70` | `FUN_1800343F0` |

This closes the earlier implementation-class lookup: the public export
wrappers at `0x180038B50` and `0x180038BB0` dispatch to concrete
PhonemeService methods at `0x1800340E0` and `0x1800343F0`,
respectively. Their concrete bodies and the relevant adapter helpers are
included in the focused static report. The verified
setSyllableSegArrayByLangID handoff and cursor-return sequence are
summarized near the end of this document.

Other exported service methods include
`setLyricsAndPhonemesByAutoPriority`,
`setSyllableSegArrayByLangID`, `candidatePhonemes`,
`defaultLyricsSegment`, user-default language/lyric/phoneme accessors,
and lyric/phoneme normalization APIs. Their exact argument and ownership
contracts are being recovered separately.

The VSM service API is distinct from the S5API slot-6/slot-10 renderer path.
It does not, by itself, prove how a generated phone sequence is serialized
into the 0x28-byte S5API phone-event records.

## Common G2PAManager wrapper ABI

The common `G2PAManager.dll` exports wrappers around a language-specific
manager interface. For the `WG2PAManager` object, the decompiled wrappers
use these virtual offsets:

| Operation | G2PA manager vtable offset |
|---|---:|
| `defaultLyric` | `+0x10` |
| `inputtingLyrics` | `+0x18` |
| `setLyricsAndPhonemes` | `+0x20` |
| `canConvert` | `+0x28` |
| `setPhonemes` | `+0x30` |
| `setSyllableSegArray` | `+0x38` |
| `deleteNote` | `+0x40` |
| `normalizeAllPhonemes` | `+0x48` |
| `normalizeRangedPhonemes` | `+0x50` |
| `normalizeAllLyrics` | `+0x58` |

These are interface dispatch offsets, not stable JNI/native ABI function
signatures. The exported wrappers validate null arguments before invoking
the interface. The interface and syllable-array wrappers include RTTI
checks against the common G2PA5 interface classes.

The common module also exports:
- `WG2PAManagerIF_createManager`;
- `WG2PAManagerIF_createSyllableSegArray`;
- `SyllableSegArrayArray_create/destroy/size/syllableSegArray/append`;
- `SyllableSegArray_create/destroy/append/size/syllable/phonemes`.

This establishes a separate syllable-segment result container with
syllable and phoneme accessors. It does not yet establish that these
segments contain renderer-time positions.

## Language-specific manager implementation: Korean sample

The supplied `G2PAManager_KOR.dll` exports
`G2PACreateManager(languageValue, wideString)`. Its constructor creates a
`G2PA5::G2PAManager` object of 0x48 bytes, stores the first argument as a
32-bit value at object `+0x10`, and copies the wide string into an owned
field beginning at object `+0x18`. The semantic meaning of the string
argument and its lifetime contract are not yet confirmed.

The manager's referenced candidate vtable includes:
- `+0x20` -> `FUN_1800052a0`, consistent with
  `setLyricsAndPhonemes`;
- `+0x28` -> `FUN_180005760`, consistent with `canConvert`;
- `+0x30` -> `FUN_180005780`, consistent with `setPhonemes`;
- `+0x38` -> `FUN_1800057f0`, consistent with
  `setSyllableSegArray`;
- `+0x40` -> `FUN_180005800`, consistent with `deleteNote`;
- `+0x48` -> `FUN_1800058c0`, consistent with
  `normalizeAllPhonemes`.

The `setLyricsAndPhonemes` implementation is note-aware: it enumerates
objects through an input interface, obtains per-item string data, invokes
interface methods to update phonemes, and returns an output count through
an integer pointer. It also normalizes two specific Unicode marks before
processing: U+30FC and U+2212 are rewritten as ASCII hyphen U+002D. The
precise types and meanings of all its opaque arguments are not yet proven.

The `setPhonemes` implementation validates the supplied interface and
string input, then invokes a virtual setter with a local flag and the
manager's stored language value. The `normalizeAllPhonemes` implementation
iterates note-like objects, checks language IDs, and invokes phoneme-related
methods on each object. These observations indicate that G2PA is integrated
with a structured note/part interface; it is not merely a stateless
`String -> String` function.

Other language modules (English, Japanese, Chinese and Spanish) are
separate DLLs with their own code/data. A future Android implementation
must keep language-specific model/configuration data pluggable rather than
hard-code the Korean implementation as the universal G2P backend.

## VSM Note and MidiPart phone-related API surface

The Note bridge exposes a concrete G2PA adapter subobject.
`VIS_VSM_WIVSMNote_getG2PANote` checks the decorated
`Yamaha::VOCALOID::VSM::G2PANote` type and, on success, returns the
pointer stored at Note `+0x338`. VSM.dll contains both the
`G2PANote` implementation type and the `G2PA5::IG2PANote` interface
type. This establishes that a VSM Note can expose a G2PA-facing Note
adapter; it does not establish a portable layout for that native object
or the lifetime of the returned pointer.


The VSM export inventory contains the following note and part methods:

| API family | Recovered methods of interest |
|---|---|
| MidiPart | `g2paManagerTargetNote`, `getG2PAMidiPart` |
| Note | `getG2PANote`, `phonemes`, `setPhonemes`, `isValidPhonemes`, `langID`, `setLangID`, `lyric`, `setLyric` |
| Note phoneme positions | `numPhonemePosition`, `phonemePosition`, `numOriginalPhonemePosition`, `originalPhonemePosition`, `setEditedPhonemePosition`, `resetEditedPhonemePosition`, `resetAllEditedPhonemePosition`, `beginPhonemePosition`, `endPhonemePosition`, `acceptablePhonemePositionRange`, `consonantOffset` |

This provides a concrete lead for the missing timing bridge: the editor
has note-level phoneme-position state in addition to a phoneme string.
Those position APIs must be inspected before deriving phone intervals from
the note's total duration. Their units, normalization range, relation to
G2PA syllable segments, and conversion to seconds/frames remain unproven.

## Japanese G2PA nested result construction

The Japanese manager's `FUN_180003B90` builds an intermediate ordered
collection of syllable entries and calls `FUN_1800014B0` at callsite
`0x1800040B9`. The helper allocates a
`G2PA5::SyllableSegArrayArray`, then for each outer item allocates a
`G2PA5::SyllableSegArray` and appends each pair of stored strings via
the inner array vtable at `+0x20`. It appends each inner array to the
outer array via `+0x18`. This confirms that the nested structure is
constructed as the Japanese manager's result container.

This result shape still does not identify whether the outer index is a
Note index, a language group, or another manager-level grouping. Do not
zip outer arrays to the VSM Note list without the concrete
`FUN_1800340E0` / `FUN_1800343F0` implementation proving the association.
The two strings in each inner item remain syllable and phoneme text, not
timed intervals.

## Concrete VSM G2PA Note adapter and per-Note accessors

RTTI resolves the concrete VSM adapter vftable at
`0x180363B68` for `Yamaha::VOCALOID::VSM::G2PANote`. Its G2PA
interface-facing slots line up with calls made by the Japanese manager's
`FUN_1800062D0`:

| `IG2PANote` operation | Interface slot | VSM adapter implementation | Confirmed behavior |
|---|---:|---:|---|
| owner G2PAMidiPart adapter | `+0x00` | `FUN_1801333C0` | returns the embedded G2PAMidiPart adapter at the owning MidiPart's `+0x828` field |
| next same-key Note cursor | `+0x10` | `FUN_180133430` | returns the next Note adapter in the same Note `+0x2C` grouping |
| previous same-key Note cursor | `+0x18` | `FUN_180133480` | returns the previous Note adapter in the same Note `+0x2C` grouping |
| lyric getter | `+0x20` | `FUN_1801334D0` | returns the Note's string object at `+0x88` |
| phoneme getter | `+0x28` | `FUN_1801334F0` | returns the Note's string object at `+0xA8` |
| phoneme-validity getter | `+0x30` | `FUN_180133510` | returns the byte at Note `+0xC8` |
| lyric setter | `+0x38` | `FUN_180133520` | updates the `+0x88` string through `FUN_1801391C0` |
| phoneme setter | `+0x40` | `FUN_180133550` | calls `FUN_180139420`; rejects when Note `+0x110` is set |
| language-ID getter | `+0x48` | `FUN_1801335B0` | returns the 32-bit value at Note `+0xCC` |

This mapping is not based on method names alone. In Japanese
`FUN_1800062D0`, the manager reads the current syllable through Note
slot `+0x20` and phoneme text through `+0x28`, writes changed syllables
through `+0x38`, checks validity through `+0x30`, writes generated
phoneme text through `+0x40`, and checks language through `+0x48`.
The concrete VSM adapter implementations access the corresponding
Note fields listed above.

The adapter's other slots include manager/update helpers at `+0x50`
and `+0x58`; those are distinct from the six basic
`IG2PANote` getter/setter calls above. The byte at Note `+0x110`
acts as a rejection condition in the VSM phoneme setter; its broader
meaning is not established here.

### Concrete Note setter options and result-code storage

The focused Note ABI report provides the following concrete setter path:

- `VIS_VSM_WIVSMNote_setLyric` dispatches through Note vtable byte offset
  `+0x1E8`. The G2PA adapter implementation `FUN_180133520` calls
  `FUN_1801391C0(note, lyricString, 0x0F)`, stores the returned integer
  at Note `+0x10`, and returns true only when that integer is zero.
- `VIS_VSM_WIVSMNote_setPhonemes` dispatches through Note vtable byte
  offset `+0x1F0`. The G2PA adapter implementation `FUN_180133550`
  rejects the write gate at Note `+0x110` with result code `9`;
  otherwise it calls `FUN_180139420`, stores that result at Note
  `+0x10`, and returns true only for zero.
- The shared phoneme writer returns `2` for a null phoneme string and
  `0x36` when normalization produces an empty result. Other nonzero
  values remain uninterpreted until their callers are traced.
- Both setters use Note `+0x10` as the last setter result field. It is
  not the phoneme language ID, validity flag, or write-block gate.

The lyric writer's option word `0x0F` is recovered from
`FUN_180133520`; the Japanese G2PA phoneme writer uses option word
`0x0F` and mode `0x26`. The latter mode clears edited phoneme-position
overrides as described below. Android now represents the lyric options,
phoneme options/mode, and known phoneme error codes as request/readback
values, but no portable VSM pointer or setter ABI is claimed.

The shared write implementation `FUN_180139420` takes a Note pointer,
a wide-character phoneme string, pointers to a byte and a 32-bit value,
a 32-bit option word, and a 16-bit mode value. Its body establishes these
field effects:

- Null phoneme text returns error `2`; the 32-bit value must be below
  `0x80`; the input is copied and normalized through
  `FUN_1801341A0`; an empty normalized result returns error `0x36`.
- On success, the normalized phoneme string replaces Note `+0xA8`,
  the byte pointed to by the third argument is copied to Note `+0xC8`
  (the same byte exposed by `isValidPhonemes`), and the 32-bit value
  is copied to Note `+0xCC` (the value exposed by the G2PANote
  language-ID getter).
- On the Japanese G2PA path, `FUN_1800062D0` calls
  `IG2PANote +0x40` with the phoneme text, a pointer to validity byte
  `1`, and a pointer to the active manager language ID.
- Adapter `FUN_180133550` forwards those three register arguments and
  appends option word `0x0F` plus 16-bit mode `0x26` on the stack.
  The separate public `VIS_VSM_WIVSMNote_setPhonemes` wrapper's
  `+0x1F0` target `FUN_1801393C0` uses the same option/mode constants
  while forwarding its incoming string/validity/language arguments.
- Option-word bit 0 creates an `UpdatePhonemesCommand` containing the
  previous Note string, validity byte, and language ID when the owning
  MidiPart is not in the observed restricted state. Bit 1 queues an
  update event (observed event fields `0x16` and `0x0B`); bit 3 sets
  the owning MidiPart byte at `+0x62`. The purpose of bit 2 and the
  public names for these events/flags are not established.
- Mode `0x26` is forwarded to `FUN_18013C0F0`. The handler
  branches on bits `0x02`, `0x04`, and `0x20`:
  - `0x02` queries the first stored phoneme-position entry through
    `FUN_180136490(note, ..., 0)` and routes the returned entry to
    `FUN_180135E60`.
  - `0x04` queries the last entry through
    `FUN_180136620(note, ..., count - 1)` and routes it to the same
    mutation helper.
  - `0x20` walks the entire position tree rooted at Note `+0xE8`
    and calls `FUN_180135E60` for each stored entry.
  The count is obtained by walking that tree through
  `FUN_1801357C0`. Thus `0x26 = 0x02 | 0x04 | 0x20` visits the
  first and last entries and every stored position entry.
- The mode handler clears rather than recreates those edits. For each
  selected key it calls `FUN_180135E60` with the packed position
  record's high-byte flag set to zero. In this branch
  `FUN_180135E60` removes the existing node from the Note `+0xE8`
  position tree. With the Japanese caller's two trailing boolean
  arguments set to `1`, it first queues an
  `UpdateEditedPhonemePositionCommand` for undo, then updates the
  owning MidiPart's edited-position min/max range and calls
  `FUN_180129090`. That helper locks the MidiPart position-cache
  mutex at `+0x380`, invokes the cached object's vtable `+0x18`
  when present, clears the cached pointer at `+0x378`, and unlocks.
  `FUN_180135920` additionally enqueues Note update event
  `(0x17, 0x0B)` on the owning part. Therefore the Japanese writer's
  mode `0x26` resets all edited phoneme-position entries when new
  phoneme text is committed, records the reset for undo, refreshes the
  edited-position range, invalidates its cached range object, and emits
  the Note update event; it is not merely a boundary read or a
  display-only flag.
- A distinct alternate Note update path `FUN_180133BD0` calls the
  same writer with option word `0x0E` and mode `0`, so these
  defaults are specific to the Japanese G2PA adapter path rather than
  universal Note-write constants.

This is the actual storage path used by G2PA's
`IG2PANote +0x40` implementation `FUN_180133550`, which delegates to
`FUN_180139420`. The Android tail update record now preserves the
Japanese path's known write arguments: phoneme text, validity `true`,
manager language ID, option word `0x0F`, and mode `0x26`. The native
helper call itself is not yet wired into JNI; the plan remains a
reproducible write request rather than a completed VSM invocation.

## VSM G2P operation returns a concrete Note adapter

Two concrete PhonemeService implementations connect the exported service
methods to their internal language-manager handlers:

- `FUN_1800340E0`, behind `setLyricsAndPhonemesByLangID` at service
  slot `+0x50`, obtains the caller's G2PA Note cursor through the input
  object's `+0x3A0` accessor and delegates to the service's internal
  `+0x48` handler.
- `FUN_1800343F0`, behind `setSyllableSegArrayByLangID` at service
  slot `+0x70`, follows the same output-cast path but delegates through
  internal service slot `+0x68`.

Both handlers return a G2PA Note cursor. On success, the export wrapper
RTTI-casts the returned `G2PA5::IG2PANote` cursor to the VSM
`Yamaha::VOCALOID::VSM::G2PANote` adapter and returns the underlying
VSM Note pointer stored at adapter `+0x08`.

## Language-specific G2P dispatch and consumed-Note cursor

The internal PhonemeService handlers are:

| Internal slot | Handler | G2PA manager slot | Operation |
|---:|---|---:|---|
| `+0x48` | `FUN_1800341A0` | `+0x20` | lyrics and phonemes |
| `+0x68` | `FUN_1800344B0` | `+0x38` | apply a syllable-segment array |

Both handlers select a language-specific manager from the balanced lookup
tree rooted at PhonemeService `+0x18`, keyed by the requested language ID.
They obtain the G2PAMidiPart adapter through the incoming G2PANote cursor's
`+0x00` method, then call adapter slot `+0x20`
(`FUN_180120800`) to obtain a context/status value that is passed to the
language manager. This is not the current Note lyric; the language manager
reads that through G2PANote slot `+0x20`.

On success, the language manager reports how many Notes it consumed.
VSM initializes the returned cursor to the input cursor and advances it
that many times through G2PANote slot `+0x10`. The returned pointer is
therefore the first unconsumed cursor position, not simply an integer
offset into the whole MidiPart Note vector.

### Candidate entry to language-specific segment-application dispatch

The producer and consumer sides now establish the candidate language-ID
contract at the VSM ABI boundary:

- `CandidateSyllableArray.size` dispatches through candidate vtable
  `+0x08`; `langID(index)` dispatches through `+0x10`; and
  `syllableSegArray(index)` dispatches through `+0x18`.
- The concrete `langID(index)` implementation
  (`FUN_180032180`) bounds-checks the index and returns the first
  32-bit field of the indexed 0x20-byte candidate record.
  `FUN_1800321A0`, behind the segment-array accessor, resolves the
  matching record's syllable/phoneme pairs into its inner
  `SyllableSegArray`.
- The candidate producer `FUN_1800335E0` enumerates language keys from
  the PhonemeService language-priority tree at `+0x28`. For each key it
  calls `FUN_180035370`, which looks up the language manager in the
  manager tree at `+0x18` and invokes that manager's candidate-generation
  method. The producer stores the same 32-bit key in the candidate
  record, so the language ID is attached to each candidate, not to the
  outer array as a single global value.
- `VIS_VSM_PhonemeService_setSyllableSegArrayByLangID` dispatches through
  PhonemeService slot `+0x70` to `FUN_1800343F0`. Its recovered
  implementation receives the selected inner `SyllableSegArray` as
  `param_3`), the 32-bit language ID as `param_4`), and an output cursor
  pointer as `param_5`). It obtains the starting G2PA Note cursor from
  the input object's `+0x3A0` accessor, then calls internal service slot
  `+0x68` (`FUN_1800344B0`) with that cursor, the same segment array,
  and the same language ID.
- `FUN_1800344B0` uses `param_4` as the lookup key in the manager tree
  at PhonemeService `+0x18`), then invokes the selected manager's
  `+0x38` `setSyllableSegArray` method. It returns the first
  unconsumed Note cursor through the output path.

The consistent indexed handoff is therefore:

```text
candidateIndex = i
languageId     = CandidateSyllableArray.langID(i)
segmentArray   = CandidateSyllableArray.syllableSegArray(i)
setSyllableSegArrayByLangID(input, segmentArray, languageId, outCursor)
```

The ID and inner array must come from the **same candidate index**. Using
an ID from one entry with another entry's segment array can dispatch the
segments to a different language manager. VEA's current app-side path
preserves this pairing: `G2paCandidateSyllableArray.select(i)` returns
both values from one entry; `VocaloidAiEngineAdapter` rejects a selected
candidate whose ID differs from the requested manager ID and preserves
the selected index/ID on the bound application plan. The regression test
`selectedCandidateIndexAndLanguageFlowIntoBoundSegmentPlan` covers the
successful Japanese ID-0 path, while
`selectedCandidateCannotBeAppliedThroughAnotherLanguageManager`
covers a mismatched manager.

### Recovered VOCALOID7 managed/UI callsite

The missing caller is present in the ILSpy decompilation of the supplied
`VOCALOID7.dll` (CLR IL-only assembly), in
`Yamaha.VOCALOID.MusicalEditor.FloatingInputField` and the VSM wrapper
classes. This closes the host-side candidate-selection path.

1. `OnNoticeTextChangeTimerTick` calls
   `Note.CandidatePhonemes(lyrics)`. The note extension forwards this to
   `App.PhonemeService.CandidatePhonemes(note, lyrics)`, which calls
   `VIS_VSM_PhonemeService_candidatePhonemes` and materializes the
   returned native candidate array.
2. `WIVSMCandidateSyllableArray.CandidateSyllables` iterates the
   candidate indices from `0) to `Size - 1`. For each identical index
   `i), it constructs `CandidateSyllable(LangID(i), SyllableSegs(i))).
   The wrapper reads the language ID and inner segment list from the same
   native candidate index before disposing the native array wrapper.
3. `FloatingInputField.UpdateListBox` displays each candidate's phoneme
   strings and the language abbreviation derived from that candidate's
   `LangID`. It retains the corresponding `CandidateSyllable` object
   in `candidateSyllables`; the visible row and backing object therefore
   share the same list index.
4. The selected row reaches `SelectCandidatePhoneme()` through the
   floating-input keyboard-confirmation path and the list-item
   `OnPreviewMouseLeftButtonDown` path. The method uses
   `xListBox.SelectedIndex` to retrieve that exact backing candidate:
   `candidateSyllables[SelectedIndex]`.
5. The selected object's `SyllableSegs` and `LangID) are passed together
   to `Note.SetSyllables(candidateSyllable.SyllableSegs,
   candidateSyllable.LangID)`. The note extension forwards both to
   `WIVSMPhonemeService.SetSyllableSegsByLangID`.
6. `SetSyllableSegsByLangID` builds a native
   `G2PA5::SyllableSegArray` by appending every managed segment, then
   calls `VIS_VSM_PhonemeService_setSyllableSegArrayByLangID` with the
   original `langID` and an output pointer for the next Note handle.
   The native wrapper returns that handle as a managed `WIVSMNote).
7. On success, `SelectCandidatePhoneme()` passes the returned Note to
   `Note.NormalizeRangedPhonemes(nextNote)` within the same VSM
   transaction. The wrapper calls
   `VIS_VSM_PhonemeService_normalizeRangedPhonemes(beginNote, endNote)`.

This is direct static evidence of the host's candidate selection contract:

```text
lyrics changed
  -> candidatePhonemes(note, lyrics)
  -> CandidateSyllable[i] = (langID(i), syllableSegArray(i))
  -> display row i / select row i
  -> SetSyllables(candidate[i].SyllableSegs, candidate[i].LangID)
  -> SetSyllableSegsByLangID(..., langID, out nextNote)
  -> setSyllableSegArrayByLangID(..., langID, outCursor)
  -> normalizeRangedPhonemes(startNote, nextNote)
```

The host therefore does **not** infer the manager ID from the selected
voicebank, nor does it use a single global candidate-array language ID.
It carries the selected candidate's stored `LangID` unchanged through
the setter call. This independently confirms the VSM-side result that
candidate language IDs are per-entry 32-bit manager keys.

The earlier lack of direct call xrefs in VSM.dll is expected for this
boundary: the caller is in the separate managed `VOCALOID7.dll`
assembly, whose P/Invoke declaration names the exported VSM wrapper.
The recovered UI callsite is static IL evidence; the proprietary editor
and native DLLs were not executed.

### Cursor traversal is restricted to a same-key Note group

The concrete implementation behind G2PANote slot `+0x10`,
`FUN_180134FF0`, resolves the owning MidiPart, searches its Note vector
using the signed 32-bit Note `+0x2C` field, and returns the next Note whose
value matches the current Note. The later Note-position trace resolves
Note `+0x2C` as the Note's `posTick` field. Slot `+0x18`,
`FUN_1801350B0`, performs the corresponding reverse traversal.

The cursor is therefore restricted to Notes with the same stored
`posTick` inside the same owning MidiPart. This establishes the grouping
key and Part scope, but it does not by itself assign the `posTick`
coordinate origin as Part-local or Sequence-relative. An app-side cursor
chain should preserve the raw Note value and the concrete Part identity
rather than recomputing the key from an assumed timeline origin.

Consequently, the cursor does not traverse every Note in the MidiPart.
A caller-side ordered cursor chain must contain only the Notes reachable
through repeated `IG2PANote +0x10` calls from the chosen starting Note.
The number consumed by G2PA is bounded to that chain.

### Inner SyllableSegArray items map sequentially to cursor Notes

The Japanese manager implementation `FUN_1800062D0`, reached through
G2PA manager slot `+0x38`, receives one `SyllableSegArray`. It reads
its size through array slot `+0x08`, then for each array index reads
the syllable through `+0x10` and phoneme string through `+0x18`.
It compares that pair with the current G2PANote and advances the Note
cursor through `+0x10` after each processed item. The consumed count
increments once per processed inner-array item.

Thus, for this operation, inner segment 0 applies to the starting cursor
Note, inner segment 1 applies to the next Note in the same-key chain,
and so on. The manager-reported count records how many of those cursor
Notes were processed. This does not mean that the outer
`SyllableSegArrayArray` index is a Note index; an outer candidate must
first be selected, and its inner `SyllableSegArray` is then applied to
the Note cursor chain.

### Note update conditions recovered from the Japanese manager

For each inner segment, `FUN_1800062D0` performs these checks:

1. It compares the segment syllable with the Note lyric and calls the
   lyric setter only when they differ.
2. It checks G2PANote slot `+0x08`. This returns the byte at Note
   `+0x110`; when set, phoneme writes are skipped.
3. When phoneme writes are allowed, it skips the phoneme setter only
   when the existing phoneme string matches, the validity flag from
   slot `+0x30` is true, and the Note language ID from slot `+0x48`
   equals the manager language ID.
4. Otherwise it invokes the phoneme setter through slot `+0x40`.

The phoneme setter also rejects a Note when its `+0x110` byte is set.
The byte's wider application semantics remain unknown; Android names
the snapshot field `phonemeWriteBlocked` only to capture this observed
G2P write gate.

### Japanese G2PA manager tail processing after segment application

The loop in `FUN_1800062D0` does not end the language-manager operation.
It chooses one of two additional helpers according to its mode argument:

| Helper | Dispatch condition | Recovered behavior |
|---|---|---|
| `FUN_180003770` | `param_4 == 0` | scans the supplied same-key Note cursor range; for same-language Notes whose lyric passes `FUN_1800034f0`, looks ahead to the next cursor Note's lyric, lowercases it, and selects a phoneme string from a static mapping table |
| `FUN_180003660` | `param_4 != 0` | scans the supplied cursor range and handles same-language Notes whose lyric passes `FUN_1800034f0` using a constant phoneme string at `DAT_180015e28` |

Both helpers respect the G2PANote phoneme-write gate at slot `+0x08`,
write through slot `+0x40`, and stop when the cursor reaches the supplied
end cursor or becomes null. The simple helper recognizes an already-valid
`N\\` phoneme string with a matching language ID as a no-op. The exact
fixed string at `DAT_180015e28` and the context table outputs are decoded
below from the Japanese DLL's `.rdata` bytes.
The mode byte is supplied by VSM, rather than being an intrinsic
constant of the Japanese manager. In the concrete VSM handler
`FUN_1800344B0`, VSM obtains the G2PAMidiPart adapter from the starting
G2PANote cursor, calls its slot `+0x20` (`FUN_180120800`), and passes
that returned byte as the Japanese manager's `param_4` when invoking
manager slot `+0x38`.

`FUN_180120800` resolves the owning MidiTrack and a track-associated
context object, then returns that object's vtable slot `+0x100` result.
If the required context chain cannot be resolved, it returns `1`.
Consequently, the nonzero/simple branch (`FUN_180003660`, fixed
`N\\`) is the fallback/default when that context is unavailable; the
context-lookahead branch (`FUN_180003770`) is selected when the returned
byte is zero. The bundled VDM exposes the matching VoiceBank slot
`+0x100` through public API `VDM_VoiceBank_isAi`; its implementation
returns `majorVersion >= 6`. The VDM-side semantic is therefore AI
VoiceBank classification, although the host-side object wiring from
VDM to VSM remains unproven.


The output side of the look-ahead table is now decoded from the
language DLL's `.rdata` pointer table. The six ordered context groups
select these output strings:

| Group index | Phoneme string |
|---:|---|
| 0 | `N\\` |
| 1 | `N'` |
| 2 | `N` |
| 3 | `m'` |
| 4 | `m` |
| 5 | `J` |
| fallback (no group matched) | `n` |

The simple `FUN_180003660` path separately uses the literal `N\\`
from `DAT_180015e28`. These are exact wide strings recovered from
the `.rdata` bytes, not inferred phonetic categories.

The fixed string's second UTF-16 code unit is U+005C REVERSE SOLIDUS.
A Japanese UI font may display that code point with a yen-like glyph, but
U+00A5 YEN SIGN is not the stored VSM phoneme character.

VEA centralizes these exact strings in
`G2paJapanesePhonemeSymbols`. The AI VoiceBank fixed path writes
`N\\`; the context table retains its distinct values `N'`, `N`,
`m'`, `m`, `J`, and fallback `n`. The existing explicit-phone
renderer tokenizer preserves `N\\` as one token, and the recovered
S5API phone-category resolver normalizes it to `N` for nasal category 3
while retaining the original event label. Regression tests assert U+005C
and reject substituting U+00A5.

This does not port the full Japanese lyric-to-phoneme converter. The
Japanese G2PA manager must still produce its selected inner
`SyllableSegArray`; Android currently handles that candidate result and
the confirmed nasal post-pass rather than claiming a complete Kana/mora
conversion implementation.
The predicate helper `FUN_1800034f0` first applies `towlower` to the
current lyric, then compares it with a null-terminated alias list referenced
from `PTR_DAT_180019670`. Decoding those pointers against the same
`.rdata` bytes yields the exact accepted strings:

| Pointer target | Accepted lyric |
|---:|---|
| `0x180015e50` | `ん` |
| `0x180015e54` | `ン` |
| `0x180015e58` | `nn` |
| `0x180015e4c` | `n` |
| `0x180015e44` | `m` |
| `0x180015a00` | empty-string terminator |

Each pointer targets an independently null-terminated UTF-16 string;
the backing memory bytes are adjacent, but these are not suffix views of
one combined lyric. Matching is exact after the helper's `towlower`
pass. Android now exposes this predicate as
`G2paJapaneseNasalContextResolver.isNasalCarrierLyric(lyric)`, with
tests for all five aliases and negative cases.

### Japanese G2PA pronunciation lookup tables

A follow-up static-data export now walks the 11 pointer tables rooted at
`0x180019b40` and records their UTF-16 key/replacement pairs in the
`G2PAManager_JPN_RULE_TABLES.md` workflow artifact. The export reads the
table data only; it does not execute the DLL.

The recovered table roles are:

| Table | Recovered purpose |
|---:|---|
| 0 | `fa` / `tsa` and small-`a` extension mora |
| 1 | `wi`, `si`, `zi`, `tsi`, `ti`, `di`, `fi` |
| 2 | `tu` / `du` and small-`u` extension mora |
| 3 | `ye`, `kye`, `she`, `che`, `tse`, `tye`, etc. |
| 4 | `tso` / `fo` and small-`o` extension mora |
| 5–7 | `y)-series digraphs and their extended consonant variants |
| 8 | Main kana, Katakana, and ordinary Roman spelling-to-phone table |
| 9 | `ー`, `−`, and `-` all normalize to `-` |
| 10 | Nasal carrier aliases `ん`, `ン`, `nn`, `n`, and `m`; replacements are null because the nasal tail pass handles them |

The main table maps the small stop `っ` / `ッ` and the recovered
Roman aliases `ltu`, `ltsu`, `xtu`, and `xtsu` to `Sil`.
VEA's Japanese display-preview mapper now mirrors the recovered kana and
special-mora phone strings, including the AI VoiceBank fixed nasal
`N\\`, and has regression coverage for the gojūon, extension mora,
Katakana, aliases, and long-vowel normalization.

This app-side mapping remains a preview aid. The actual JPN manager
still returns nested `SyllableSegArray` objects and performs its own
context-dependent post-pass; full native G2PA invocation and complete
JPN syllabification are not yet connected to the Android synthesis
pipeline.


### Decoded next-lyric context key groups

The six key-list pointers were followed into the Japanese DLL's writable
`.data` block, which contains pointer arrays to UTF-16 strings in
`.rdata`. The arrays are null-terminated by a pointer to the empty string
at `0x180015a00`. The manager lowercases the next lyric with
`towlower`, tests groups in order, and uses the first matching output:

| Group | Output | Exact next-lyric keys |
|---:|---|---|
| 0 | `N\\` | Kana: `あ い う え お さ し す せ そ は ひ ふ へ ほ わ や ゆ よ を ゐ ゑ ア イ ウ エ オ サ シ ス セ ソ ハ ヒ フ ヘ ホ ワ ヤ ユ ヨ ヲ ヰ ヱ`; romanized: `a i u e o sa shi su se so si sha shu she sho ha hi fu he ho hya hyu hye hyo wa wi wu we wo ya yu ye yo`; marks: `ー − -` |
| 1 | `N'` | Kana: `き ぎ キ ギ`; romanized: `kya ki kyu kye kyo gya gi gyu gye gyo` |
| 2 | `N` | Kana: `か く け こ が ぐ げ ご カ ク ケ コ ガ グ ゲ ゴ`; romanized: `ka ku ke ko ga gu ge go` |
| 3 | `m'` | Kana: `み び ぴ ミ ビ ピ`; romanized: `mya mi myu mye myo bya bi byu bye byo pya pi pyu pye pyo` |
| 4 | `m` | Kana: `ま む め も ば ぶ べ ぼ ぱ ぷ ぺ ぽ マ ム メ モ バ ブ ベ ボ パ プ ペ ポ`; romanized: `ma mu me mo ba bu be bo pa pu pe po` |
| 5 | `J` | Kana: `に ニ`; romanized: `nya ni nyu nye nyo` |
| fallback | `n` | no key in groups 0–5 matched, including an empty/missing following lyric |

The caller's next-Note filtering is significant. When the next cursor Note
has the manager language ID, its lyric is used for the lookup. When it has a
different language ID, only a lyric exactly equal to `-` is appended;
other foreign-language lyrics leave the lookup input empty and therefore
select the fallback `n`. If there is no next cursor Note, the lookup input
is also empty.

Android now has the pure lookup helpers
`G2paJapaneseNasalContextResolver.resolve(nextCursorLyric)` and
`resolveNextNote(nextNote, managerLanguageId)`. The latter mirrors the
native next-cursor filter: it accepts any lyric from a same-language Note,
but only the exact `-` marker from a foreign-language Note. Unit tests cover
all six output groups, case-normalized romanization, separators, fallback,
and these language/rest rules. The exact current-lyric trigger is exposed as
`isNasalCarrierLyric(lyric)` and recognizes `ん`, `ン`, `nn`, `n`,
and `m`.

The exclusive post-processing cursor interval is represented by
`G2paJapaneseNasalTailRangePlanner`: it begins at the previous same-key
Note (or the input Note when there is no previous cursor) and ends at the
cursor left after the per-segment loop. Its tests cover previous-Note
inclusion, empty consumption, and the null-cursor endpoint.

`G2paJapaneseNasalTailUpdatePlanner` consumes that interval, the Note
snapshots, the manager language ID, and the selected mode. It returns only
the phoneme writes required by the native conditions: current Note language
match, exact nasal-carrier alias, open phoneme-write gate, and not already
valid with matching text/language. Its contextual mode uses the next Note
filter and six-group table; its fixed mode requests `N\\`. Tests cover
both modes, blocked/foreign/non-alias Notes, valid no-op Notes, and the
exclusive cursor endpoint being usable as look-ahead context.

Both planners are read-only app-side models. They do not invoke a VSM setter,
mutate Note state, or yet participate in the actual editor's phoneme-update
flow. The main `G2paSyllableSegArrayPlanner` therefore continues to mark
the native language-manager tail pass as required rather than claiming it
is fully integrated.

Evidence: Ghidra static analysis run #301 supplies the functions and
`.rdata` output strings; run #304 additionally exports
`G2PAManager_JPN.dll.data.bin` and resolves the six pointer arrays at
`0x18001e340`, `0x18001e280`, `0x18001e5d0`,
`0x18001e1d0`, `0x18001e0a0`, and `0x18001e300`.
Workflow run [47512298511](https://github.com/Kmj130830/VEA/actions/runs/47512298511).
No vendor code was executed.

## VSM CandidateSyllableArray view

The VSM `CandidateSyllableArray` vftable at `0x18035A620` exposes
three indexed operations:

| Operation | Interface slot | Implementation | Observed behavior |
|---|---:|---|---|
| size | `+0x08` | `FUN_180032170` | returns the candidate-record count |
| `langID(index)` | `+0x10` | `FUN_180032180` | returns the 32-bit language ID stored in that candidate record |
| `syllableSegArray(index)` | `+0x18` | `FUN_1800321A0` | creates an inner G2PA SyllableSegArray and copies that candidate's ordered syllable/phoneme pairs into it |

The candidate records have a 0x20-byte stride. The indexed segment-array
method iterates the selected record's string-pair collection and appends
each pair through the new SyllableSegArray's `+0x20` method. Therefore
language ID belongs to each candidate entry, not to the collection as
a whole. Android represents this as
`G2paCandidateSyllableArray(List<G2paSyllableSegCandidate>)`; a caller
selects one candidate, then passes its inner array to the Note-cursor
planner.

### Japanese manager registration key and Note language ID

The common `G2PAManager.dll` loader maps selector `0` to `G2PAManager_JPN.dll`.
VSM PhonemeService slot `+0x08` (`FUN_180032980`) registers a manager in
the balanced tree at PhonemeService `+0x18`: its second argument is checked
against the inclusive range `0..4`, used as the tree key, and its third
argument is stored as the manager pointer.

The Japanese `setSyllableSegArrayByLangID` handler
(`FUN_1800344B0`) searches that same tree using its `param_4` integer
argument before dispatching to the selected manager's `+0x38` method.
Thus a call that reaches the registered JPN manager must use tree key `0`.

The JPN manager's `G2PACreateManager` constructor writes `0` to its
32-bit field at `+0x10` and the loader selector to `+0x14`. Its vtable
slot `+0x08` is `FUN_180003350`, which returns the field at `+0x10`.
The Japanese per-segment method `FUN_1800062D0` obtains its manager
language ID through that getter and uses it for the Note `+0xCC` language
comparison and phoneme-setter argument. The actual Japanese manager
language ID in this supplied build is therefore **0**; the field remains
32-bit even though this JPN implementation returns zero.

### CandidateSyllableArray ID production

The candidate producer is PhonemeService vtable slot `+0x28`,
`FUN_1800335E0`. The public `candidatePhonemes` path reaches it through
`FUN_180033580`, which supplies the current Note and lyric context.
`setLangPriority` (`FUN_180032AB0`) addresses the language-priority tree
at PhonemeService `+0x28` by its 32-bit `param_2` key and updates the
priority value stored in that entry. `FUN_1800335E0` calls
`FUN_180034F10` to enumerate that priority state and copy the language-ID
keys into its ordered candidate-generation list.

For each listed ID, `FUN_1800335E0` calls `FUN_180035370` with that
same ID. `FUN_180035370` searches the manager tree at PhonemeService
`+0x18` using the ID and, when found, invokes the selected manager's
`+0x18` candidate-generation method. When it builds the returned
`CandidateSyllableArray`, `FUN_1800335E0` writes the same ID as the
first 32-bit field of each 0x20-byte candidate record, alongside that
candidate's inner syllable/phoneme pairs.

`CandidateSyllableArray.langID(index)` (`FUN_180032180`) returns that
first 32-bit field unchanged. Therefore the candidate's `langID` is
the same key used to select the language-specific manager that produced
its syllable/phoneme choices; it is not a separate guessed mapping.
Because the registered JPN manager is stored under key `0`, Japanese
candidate entries produced from that manager carry `langID == 0`.

The candidate list is filtered/ordered through the PhonemeService's
language-priority state, so an entry exists only when that path yields
a candidate from the corresponding registered manager. This completes
the static data-flow link from the JPN registration key to the candidate
record and the Note language ID written by the JPN manager.

VEA's Japanese integration therefore correctly requires ID `0` while
keeping the underlying value 32-bit for ABI fidelity. The exact external
UI callsite that takes a selected candidate and calls
`setSyllableSegArrayByLangID` is still not recovered; the producer-side
identity of the candidate ID is now established independently.

## G2PAMidiPart adapter

RTTI resolves `Yamaha::VOCALOID::VSM::G2PAMidiPart` at vftable
`0x180363378`. The first four adapter operations are:

| Adapter slot | Implementation | Confirmed behavior |
|---|---|---|
| `+0x00` | `FUN_180120690` | indexes the MidiPart Note vector and returns that Note's G2PANote adapter at Note `+0x338` |
| `+0x08` | `FUN_180120700` | returns the Note vector count |
| `+0x10` | `FUN_180120720` | stores the owner Note pointer as the MidiPart's G2PA target Note |
| `+0x18` | `FUN_180120770` | invokes the Note update helper `FUN_180125650`; its remaining mode semantics are opaque |

The following slots bridge through a MidiTrack and a manager-like
object using further virtual calls. Their operation-specific contracts
remain under investigation. This adapter confirms that G2PA sees an
ordered Note collection, can resolve a Note by index, and can mark a
target Note, but it does not imply that the Japanese manager's outer
`SyllableSegArrayArray` index is identical to the MidiPart Note index.

## Android cursor and application models

- `G2paCandidateSyllableArray` preserves the indexed language-tagged candidate choices.
- `G2paSyllableSegArray` preserves the selected candidate's ordered syllable/phoneme pairs.
- `G2paNoteCursorAdvance` records the consumed count within a caller-supplied same-key cursor chain, not the whole MidiPart Note list.
- `G2paSyllableSegArrayPlanner` produces a read-only per-cursor-Note update plan using the recovered Japanese manager's lyric and phoneme setter conditions.

- `G2paNoteCursorChain` partitions by the concrete Part ID and the raw
  Note `posTick` value, and retains the Part Note-vector order.
- `G2paVeaCursorInputMapper` requires the Part-construction layer to supply
  both Note-vector membership/order and each Note's stored `posTick`; it
  does not infer either the Part/Clip relationship or the tick origin.

These app-owned models do not retain native pointers, execute vendor
setters, split phoneme strings, assign timing, or claim that segment
positions are the Note phoneme-position vector.

## Android consequences

The app now has lossless values for the G2PA candidate choices, selected
syllable/phoneme pairs, per-Note G2PA fields, and a read-only application
plan for the Japanese manager's same-key Note cursor chain. The planner does
not create renderer timing and is not assumed to be the policy for every
language-specific G2PA module.

The next bridge should recover, in order:

1. the exact input/output argument and ownership contracts of
   `setLyricsAndPhonemesByLangID` and `setSyllableSegArrayByLangID`;
2. the conversion and lifetime path from the language manager's
   `SyllableSegArrayArray` to VSM's indexed
   `CandidateSyllableArray` choices;
3. how each generated phoneme label is associated with the Note's
   original/edited phoneme-position vector, including the vector's
   interval-boundary semantics;
4. how those Note-level positions and labels become the S5API 0x28
   source records and later 0x38 renderer event rows;
5. how the recovered source records feed the existing Megpoid Dense
   input builder without using the temporary equal-duration aligner.

Until those steps are confirmed, Android should keep lyrics, explicit
phoneme text, G2PA output, phoneme-position values, and timed renderer
phone events as separate models. The current Megpoid Dense input builder
must not consume an equal-subdivision approximation as though it were a
native render input.

## Evidence sources

- `G2PAManager.dll` static report, Ghidra run #286:
  `VEA-G2P-decompilation-reports/G2PAManager.md`.
- `G2PAManager_KOR.dll` static report, Ghidra run #286:
  `VEA-G2P-decompilation-reports/G2PAManager_KOR.md`.
- `VSM.dll` export inventory and wrapper decompilation, Editor analysis
  run #40 and focused G2P bridge trace run #41.
- `docs/S5API_PHONE_EVENT_INPUT_ABI.md` for the separate S5API input
  record layout.

All findings are static observations. No Windows native DLL was executed.


## SyllableSegArray result-container layout and Android value model

The common wrapper's constructor allocates a 0x20-byte
`G2PA5::SyllableSegArray` object and zeroes its three data qwords after
its vftable pointer. Its methods dispatch as follows:

| Wrapper | Virtual offset | Arguments passed |
|---|---:|---|
| `SyllableSegArray_size(array)` | `+0x08` | array |
| `SyllableSegArray_syllable(array, index)` | `+0x10` | array, index |
| `SyllableSegArray_phonemes(array, index)` | `+0x18` | array, index |
| `SyllableSegArray_append(array, syllable, phonemes)` | `+0x20` | array, two non-null string pointers |

The containing `SyllableSegArrayArray` accepts only an object that passes
RTTI checks for `ISyllableSegArrayArray` and `ISyllableSegArray`, then
calls its append method at virtual offset `+0x18`. Its size and indexed
accessors use `+0x08` and `+0x10`, respectively. This is a nested,
indexed syllable-result container, not a flat list of timed phones.

Android now has an app-owned snapshot model:

- `G2paSyllableSegment(syllable, phonemes)`;
- `G2paSyllableSegArray(segments)`.

The value model preserves both strings exactly and deliberately does not
split `phonemes`, normalize aliases, assign phone durations, or convert
syllable segments into `VsmPhoneEvent`. Tests cover whitespace preservation,
empty strings and an empty result array. This is a portable result container
only; it is not yet connected to a live language-specific G2PA backend.


## Note phoneme-position storage facts — Ghidra run #10

The focused VSM wrapper report confirms two distinct position collections on
the concrete Note object:

- **Original position vector:** begin pointer at Note `+0xD0`, end pointer
  at `+0xD8`; element stride is 4 bytes. The original count is
  `(end - begin) / 4`. `originalPhonemePosition(index)` reads a uint32
  element from this vector (out-of-range returns zero in the wrapper).
- **Edited position view:** the wrapper obtains a temporary begin/end view
  through `FUN_180135590(note, localVectorView)`. The current edited count
  is also `(end - begin) / 4`. `phonemePosition(index)` and
  `beginPhonemePosition()` call `FUN_1801356b0` to read an edited value.
  `endPhonemePosition()` reads the last edited value when available and
  otherwise falls back to the 32-bit field at Note `+0x30`.
- **Edit path:** `setEditedPhonemePosition(index, value)` first calls
  `FUN_18013c530(note)` as a validity/editability check, then calls
  `FUN_180135b60(note, index, valueAndFlags)`. The reset wrappers use the
  same helper with reset-mode flag bits. The exact flag semantics and helper
  validation are still being decompiled.
- **Range query:** `acceptablePhonemePositionRange(index)` invokes
  `FUN_1801361f0(note, local16ByteResult, index)` and returns the first
  64-bit qword from the result. Until that helper is inspected, this return
  must not be treated as an ordinary single numeric bound.
- **Consonant offset:** the wrapper dispatches through Note vtable offset
  `+0x330`; on a null/wrong interface it returns `0x80000000`. Its unit
  and relationship to the position array are not yet established.

The Android snapshot model
`VsmNotePhonemePositionSnapshot(originalRawU32, editedRawU32)` now keeps
both arrays separate and preserves values as unsigned 32-bit integers carried
in Kotlin `Long`. It deliberately assigns no time unit and provides no
conversion to seconds, sample positions, ticks, or note-normalized fractions.
Regression tests cover the unsigned boundary values, different original and
edited counts, and independent array preservation.

**Still unresolved:** how G2PA syllable results populate the Note's edited
position view, and how the resulting positions become the S5API 0x28-byte
source event records. The raw position coordinate itself is resolved by the
follow-up below: it is a tick offset relative to the owning Note's
`posTick`. The snapshot remains a lossless ABI-side value model, not a
completed G2PA-to-renderer timing bridge.

Evidence: `VEA-VSM-S5API-owner-slots` artifact from Ghidra run #10,
`VSM_G2P_PHONE_ABI.md`, Note wrappers at RVAs corresponding to
`VIS_VSM_WIVSMNote_originalPhonemePosition`,
`VIS_VSM_WIVSMNote_phonemePosition`,
`VIS_VSM_WIVSMNote_numOriginalPhonemePosition`,
`VIS_VSM_WIVSMNote_numPhonemePosition`,
`VIS_VSM_WIVSMNote_setEditedPhonemePosition`, and
`VIS_VSM_WIVSMNote_endPhonemePosition`.


### Corrected edit storage: sparse override tree, not a second array

The internal helper report resolves an important ambiguity in the earlier
“edited position array” description. The edited values are stored sparsely in
a balanced tree rooted at Note `+0xE8`, not in a second flat uint32 vector.
Each non-sentinel tree node uses:

- node `+0x20` (`plVar[4]`): the phoneme-position index;
- node `+0x28` (`plVar[5]`): the raw 32-bit edited position value.

`FUN_180135590` walks the Note's original position vector at `+0xD0`,
checks the tree for an override at each index, and builds a temporary vector
view. If an indexed override exists and `FUN_18013c530(note)` says the
associated MIDI-part edit state is active, the override value is used;
otherwise that index falls back to its original uint32 value. The helper
appends each effective value through `FUN_180036930`.

`FUN_1801356b0(note, out, index)` performs the corresponding indexed read:
it returns the tree override only when the edit-state check passes; otherwise
it returns the original value at `+0xD0 + index * 4`. It also reports a
separate validity byte to its caller. This means an override is a stored
edit candidate, while the effective Note view depends on runtime edit state.

`FUN_1801357c0(note)` traverses the override tree and returns the maximum
stored index plus one; this is not the number of original positions and not
necessarily the number of populated tree nodes. The public
`numPhonemePosition` wrapper instead builds the effective temporary view and
computes its size from that view's pointer range divided by four.

The setter's native call chain is:

```text
VIS_VSM_WIVSMNote_setEditedPhonemePosition(note, index, value)
  -> FUN_18013c530(note)                 // edit-state eligibility
  -> FUN_180135b60(note, index, valueAndFlags)
       -> FUN_180136490 / FUN_180136620 // neighboring-position context
       -> FUN_180135e60(...)             // mutation / validation path
```

The setter's third argument contains a low 32-bit position value plus a
separate upper flag byte/word assembled by the wrapper. Reset operations call
the same mutation helper using reset-mode flags. The exact mutation status
codes and all upper flag meanings are still under analysis.

Android's model is therefore now
`VsmNotePhonemePositionSnapshot(originalRawU32, editedOverrides)`, where
`editedOverrides` is a list of unique `(index, rawValueU32)` entries. It no
longer models edited positions as a second complete array. The snapshot
preserves the stored data and deliberately does not apply overrides itself,
because doing so would require the same Note/MidiPart edit-state check and
possibly additional G2PA/DSE state.

The later vtable/data-flow trace identifies Note `+0x2C` as the
`posTick` coordinate origin and shows that the phoneme-position values are
relative tick offsets. Consequently, `0x78` (120) and `0x0A` (10) in
`FUN_1801361f0` are applied in that same tick coordinate system. The exact
meaning of every edit flag and the G2PA-to-Note population path remain
separate unresolved questions.


### Follow-up: position-range and mutation helper details — Ghidra run #2

The focused helper report confirms the following additional behavior.

**Effective-position lookup**

- `FUN_180135590(note, view)` iterates the original uint32 vector and
  appends one effective value for each original index.
- For each index it searches the balanced tree at Note `+0xE8`. If a
  matching key exists and `FUN_18013c530(note)` returns true, the tree's
  uint32 value is used. Otherwise the original value at Note `+0xD0` is
  used.
- `FUN_1801356b0(note, result, index)` performs the same decision for one
  index and also returns a separate validity byte. An absent/out-of-range
  original index is not silently treated as a valid position.
- `FUN_1801357c0(note)` walks the tree and returns its largest stored key
  plus one. It does not return the number of tree nodes.

**Edit eligibility**

`FUN_18013c530(note)` obtains the owning object at Note `+0x20`, verifies
that it is a MidiPart, obtains its associated manager/state object, and
returns true only when the manager's queried state equals `2`. The wrapper's
name “editability” is therefore shorthand for this recovered runtime-state
predicate; it is not simply a test for the existence of a stored override.

**Acceptable range**

`FUN_1801361f0(note, rangeOut, index)` uses the original position value
at `Note +0xD0 + index*4` as its baseline. When no previous or next linked
phoneme-position Note is found, the initial range endpoints are baseline
`-0x78` and baseline `+0x78`. When a linked neighboring Note exists, the
helper consults that Note's effective position view and additional Note /
MidiPart virtual methods to calculate a tighter lower or upper endpoint.
It then normalizes the result against the owning Note's field at `+0x2C`
and another MidiPart-derived conversion value.

The two output endpoints are signed 32-bit integers. The follow-up
`posTick` trace below identifies the conversion methods used here: the
neighbor Note's phoneme offset is converted to an absolute tick coordinate,
then the current Note's `posTick` is subtracted. Thus the endpoints and
the constants `0x78` (120) and `0x0A` (10) are in the Note-relative tick
coordinate system.

**Mutation and neighboring-Note propagation**

- `FUN_180135b60(note, index, packedValue, flags)` compares the requested
  value with the currently effective value, checks the previous and next
  linked phoneme-position Notes, then delegates to `FUN_180135e60`.
- Depending on the neighbor-helper results, it can also update the matching
  phoneme-position index on the previous and/or next linked Note. The
  adjustment uses the current Note's `+0x2C` field and a neighboring Note
  virtual-method result. This is why an edit cannot be modeled as a
  completely isolated single-Note value change.
- `FUN_180135e60` applies the requested lower/upper range checks when the
  corresponding flags are enabled, writes or removes the indexed balanced-tree
  entry, and maintains MidiPart-side position bounds/state. When a manager
  command context is present, it also constructs an
  `UpdateEditedPhonemePositionCommand` record for the edit history path.
- The public reset methods use the same mutation path with reset-mode flags.
  The complete meanings of all packed flag bits and all native status codes
  are not assigned by this report.

The Android snapshot remains intentionally limited to the original vector
and unique sparse override entries. It does not yet apply the eligibility
predicate, calculate the neighboring-Note range, propagate an edit to linked
Notes, or convert raw values to time. Those behaviors require the VEA-side
Note/MidiPart relationship model and a confirmed unit conversion. The current
snapshot is a lossless storage model, not an editable clone of the VSM Note.

Evidence: `VEA-VSM-Note-Position-Core` artifact from focused Ghidra run #2,
workflow run [47500093084](https://github.com/Kmj130830/VEA/actions/runs/47500093084).


### Follow-up: Note position origin and phoneme-position unit — Ghidra runs #3 and #4

The focused offset inventory initially found many unrelated `+0x2C`
accesses, including stack locals and other object types. The Note method
cluster was isolated and five small accessors were decompiled separately.

**Note position and duration fields**

The decompilation of the Note helper functions gives:

```c
FUN_1801351a0(note) = *(int *)(note + 0x2C) + *(int *)(note + 0x30);
FUN_1801351b0(note) = *(int *)(note + 0x2C) - 0x3C0;
FUN_1801351c0(note) = *(int *)(note + 0x2C) + *(int *)(note + 0x30) + 0x3C0;
```

The VSM Note API also exposes `posTick`, `duration`,
`minPosTickResizable`, and `maxPosTickResizable`. The arithmetic
identifies Note `+0x2C` as the Note's start-position tick coordinate and
`+0x30` as its duration in the same coordinate system: the first helper
forms the Note end tick, and the adjacent helpers form resize bounds around
that start/end interval. The `0x3C0` margin is observed as 960 in this
coordinate system; no musical-bar interpretation is assigned to it here.

**Neighbor conversion vtable path**

In `FUN_1801361f0`, the acceptable phoneme-position range helper:

1. obtains the previous or next linked Note;
2. reads that neighbor's effective phoneme-position view through its
   virtual method at byte offset `+0xB8`;
3. converts a selected neighbor phoneme position through its virtual method
   at byte offset `+0x190`;
4. subtracts the current Note's field at `+0x2C` to express the boundary
   in the current Note's coordinate frame.

The corresponding Note method table in the supplied VSM image has
`FUN_180135590` at slot `+0xB8` and `FUN_180137900` at slot
`+0x190`. This matches the calls in the range helper. The decompiled
conversion method is:

```c
int FUN_180137900(Note *note, int position)
{
    return *(int *)((char *)note + 0x2C) + position;
}
```

Therefore, for a neighboring Note, the method computes:

`neighbor.posTick + neighbor.phonemePosition[index]`

The range helper then subtracts the current Note's `posTick`. This is
direct evidence that the phoneme-position array stores offsets relative to
the owning Note's `posTick`, not absolute sequence ticks and not sample
indices. Because the conversion adds those offsets to a field used as
`posTick`, the offset unit is ticks.

**Android data-model consequence**

The existing snapshot remains a lossless uint32 representation; no field
layout or serialized value was changed in this step. Its semantics can now
be documented as:

- original array: Note-relative phoneme offsets in ticks, stored as uint32;
- sparse edited tree: per-index replacements in that same Note-relative
  tick coordinate system;
- conversion to absolute sequence position: `notePosTick + offsetTicks`.

The app should retain the Note's own `posTick` separately from each
phoneme offset. It must not treat an offset as an absolute project tick,
milliseconds, or audio-sample index. The sequence's tempo-event map converts
absolute ticks to elapsed seconds through `FUN_18005e9c0`; the render
scheduler then applies the selected sample rate and rounds to an integer
sample/frame position. The recovered conversion is documented below.

**Evidence and limits**

- Ghidra run #3, workflow run
  [47502790884](https://github.com/Kmj130830/VEA/actions/runs/47502790884):
  `+0x2C` memory-displacement inventory.
- Ghidra run #4, workflow run
  [47503022684](https://github.com/Kmj130830/VEA/actions/runs/47503022684):
  decompilation of `FUN_1801351a0`, `FUN_1801351b0`,
  `FUN_1801351c0`, `FUN_180137900`, and `FUN_180137910`.
- The table-slot match for `+0xB8` and `+0x190` and the Note-field
  arithmetic are static image/decompilation evidence. No native VSM code was
  executed.
- Still unresolved: the exact G2PA operation that populates original Note
  positions, edit-state and propagation behavior in an Android-side Note
  model, tempo-map conversion, and the subsequent S5API phone-event mapping.


### Follow-up: Tempo Map tick-to-seconds conversion — VSM disassembly trace

The VSM render and lyric-preparation paths call
`FUN_18005e9c0(tempoMap, startTick, endTick)`. The function operates on a
vector-like collection whose elements have an 8-byte stride:

| Entry field | Width | Observed use |
|---|---:|---|
| `+0x00` | int32 | Tempo-change tick |
| `+0x04` | int32 | Tempo value used by the time integrator |

The function searches this ordered list for the tempo active at the start
tick, then accumulates elapsed time across each tempo segment intersecting
the requested tick interval. When no earlier tempo record exists, it uses
the literal default `0x2EE0` (= 12000).

The machine-code constants and arithmetic establish this per-segment
calculation:

```text
tempoBpm       = tempoRaw / 100.0
segmentSeconds = (segmentTicks / 480.0) * 60.0 / tempoBpm
resultSeconds  = sign(endTick - startTick) * sum(segmentSeconds)
```

The constants are read as binary64 values: 480.0, 60.0 and 100.0. The
default raw tempo 12000 therefore corresponds to 120.00 BPM under the
observed `tempoRaw / 100` scaling. The function returns zero when the
endpoints are equal and preserves direction by applying a sign when the
requested interval is reversed.

This is a **piecewise tempo integration**, not a constant-BPM multiplier.
Tempo-change tick positions split the interval; each sub-interval uses the
tempo value active at that point. The vector record layout and default
value are direct observations; the interpretation of the integer tempo
field as hundredths of BPM follows from the exact arithmetic and 12000
default.

**Tick-to-render-sample conversion**

The VSM render callers take the returned seconds value and convert it using
the active render sample rate. The observed rounding form is:

```text
sampleIndex = floor(elapsedSeconds * sampleRate + 0.5)
```

The render path then subtracts the current 256-sample chunk start to obtain
the event's offset within that chunk. Thus the stages remain distinct:

```text
noteRelativePhonemeOffsetTicks
  -> note.posTick + offsetTicks
  -> tempoMapTickIntervalToSeconds(...)
  -> floor(seconds * sampleRate + 0.5)
  -> chunkIndex / frameOffset
```

This also explains why a raw phoneme-position integer must never be passed
directly to the sample scheduler. It is first made absolute using the owning
Note's `posTick`, then converted through the sequence tempo map.

**VEA implementation boundary**

The current Android `VsmMidiInputScheduler` still assumes a constant BPM
because the current VEA project model stores one project tempo. That
approximation is suitable only while the project has no tempo changes. A
future variable-tempo implementation must store ordered tempo-change events
and integrate them piecewise using the recovered rule. This step only
documents the native timebase; it does not change the Android scheduler or
claim a native render.

**Evidence and limits**

- `FUN_18005e9c0` is called from the VSM note lyric command path and the
  VSM MIDI-to-audio event preparation/render-window paths. The existing
  render report shows its result being multiplied by sample-rate values,
  rounded, and reduced to chunk-relative sample offsets.
- The machine code reads the tempo vector's begin/end pointers, uses
  8-byte entries, reads the event tick at entry `+0x00` and tempo at
  `+0x04`, and applies the 480 / 60 / 100 constants plus default 12000.
- Existing renderer artifact:
  [VSM renderer core static analysis run](https://github.com/Kmj130830/VEA/actions/runs/47363172985).
- Focused timebase trace workflow:
  [run 47504061119](https://github.com/Kmj130830/VEA/actions/runs/47504061119).
  The script/API retry status is tracked separately; the formula above was
  cross-checked against the supplied VSM.dll disassembly in the renderer
  artifact.
- Still unresolved in this stage: the producer/update ABI for tempo-map
  entries, the full inverse mapping behavior in `FUN_18005ebc0`, and any
  tick-to-phoneme alignment logic between G2PA and the Note position array.

### Android effective-position/sample timeline bridge — VEA implementation

The Android VsmNotePhonemePositionSnapshot now exposes the same separation
as the recovered VSM helpers:

- effectivePositionRawU32(index, overridesEligible) returns the original
  vector value unless the caller confirms the owning Note's MIDI Part /
  manager edit-state predicate is active.
- effectivePositionsRawU32(overridesEligible) walks the original vector in
  index order and applies eligible sparse overrides. It does not append
  override-tree keys that are outside the original vector.
- resolveEffectivePositions(...) converts each effective Note-relative tick
  offset to an absolute sequence tick and then to a rounded sample index via
  VsmTempoMap, retaining the original position index and raw offset.

The overridesEligible argument is intentionally explicit. Static analysis
shows that VSM applies stored overrides only when its runtime manager state
equals 2; the Android snapshot does not infer that state from the presence of
an override.

**Boundary retained:** this produces an indexed effective position timeline,
not timed phone events. The available evidence establishes that each value is
a Note-relative tick offset, but does not yet prove how position indices map
to G2PA phone labels or whether each value is a phone onset, boundary, or
another renderer alignment marker. The app therefore does not feed these
positions into VsmPhoneEvent intervals yet and keeps the equal-subdivision
aligner explicitly marked as a temporary test path.

Regression tests cover active/inactive override handling, stable original
index count/order, piecewise tempo integration, and conversion to samples.

### Language-manager nested G2PA result construction

A follow-up read of the language-specific Japanese manager report
(`G2PAManager_JPN.dll`, Ghidra run #296) confirms that the language engine
constructs the G2PA result as a nested container before returning it:

- `FUN_180003b90` returns a `G2PA5::SyllableSegArrayArray`.
- Its result-building loop allocates one `G2PA5::SyllableSegArray` for each
  outer result entry.
- For each inner entry, the code reads two string objects from a 0x40-byte
  record and appends the two strings through the inner array's `+0x20`
  method.
- Each completed inner array is appended to the outer array through its
  `+0x18` method.
- The common wrapper exposes the outer array's size and indexed
  `syllableSegArray()` accessor, and separately exposes each inner array's
  size, `syllable()` and `phonemes()` accessors.

Android now mirrors that ownership shape with
`G2paSyllableSegArrayArray(arrays: List<G2paSyllableSegArray>)`.
The existing `G2paSyllableSegArray` remains the inner ordered list of
`G2paSyllableSegment(syllable, phonemes)` pairs. Regression tests preserve
outer order, inner order, exact string content and empty inner arrays.

**Interpretation boundary:** the static result builder proves the nested
container shape, but the indices are not yet proven to identify VSM Notes,
lyric tokens, timing groups, or renderer events. This change preserves the
language-manager output without assigning those semantics. The remaining
trace target is the VSM PhonemeService caller that consumes the returned
outer array and applies it to Note phoneme strings / position state.


### VSM setSyllableSegArray handoff, mode source, and returned cursor

The focused VSM G2P ABI report (Ghidra artifact from workflow run
[47509248474](https://github.com/Kmj130830/VEA/actions/runs/47509248474))
allows the setSyllableSegArrayByLangID call boundary to be traced through
the concrete service helpers. This is static decompilation; neither VSM nor
the language manager was executed.

**Call order**

1. Export wrapper VIS_VSM_PhonemeService_setSyllableSegArrayByLangID
   (0x180038BB0) validates the service pointer and output pointer, then
   dispatches through the PhonemeService interface vtable at +0x70.
2. Concrete target FUN_1800343F0 calls the caller object's virtual
   +0x3A0 method to obtain its G2PA context object, then dispatches to
   PhonemeService vtable slot +0x68 (FUN_1800344B0). It supplies the
   selected inner syllable array and a local output cursor. On success,
   it converts the returned IG2PANote adapter to the concrete VSM
   G2PANote object and exposes the embedded Note pointer to its caller.
3. FUN_1800344B0 obtains the starting IG2PANote through the adapter's
   first virtual slot. Its +0x00 adapter method
   (FUN_1801333C0) resolves the owning VSM MidiPart and returns its
   G2PAMidiPart adapter stored at MidiPart +0x828.
4. The G2PAMidiPart adapter's +0x20 method
   (FUN_180120800) obtains the PhonemeService through
   FUN_180120AD0, verifies that its owner is a VSM MidiTrack, and
   follows a second lookup chain: it calls the object held by the service
   at +0x10 through vtable slot +0xA0, obtains an opaque value from
   MidiTrack vtable slot +0xC0, passes that value to the returned
   lookup object's +0x50 method, then calls the resulting object's
   +0x100 method to obtain the one-byte mode. If any required object or
   lookup is missing, it returns 1. The semantics of the +0xC0 value
   and the final +0x100 result are not yet independently named. This
   mode is not the Note language ID and is not the Note phoneme-write
   gate at Note +0x110.
5. FUN_1800344B0 looks up the language manager in the PhonemeService
   manager tree using its language-ID argument. If found, it calls that
   language manager's vtable slot +0x38 with the starting Note cursor,
   selected inner syllable array, the context-mode value, and an output
   count for Notes consumed.
6. When the language manager reports success, FUN_1800344B0 advances
   the same-key Note cursor by the returned consumed count using the Note
   adapter's +0x10 next-cursor method. It stores that resulting adapter
   cursor for FUN_1800343F0 to convert to the VSM Note pointer returned
   to the caller. A null cursor is preserved as the end-of-chain result.

**Consequences for the Japanese manager**

The Japanese setSyllableSegArray implementation receives the context-mode
value from step 4 as its mode argument. Its zero branch invokes
FUN_180003770, the contextual next-Note lookup; its nonzero branch invokes
FUN_180003660, the fixed nasal-phoneme path. Thus the Android planner's
CONTEXTUAL_NEXT_NOTE / FIXED_NASAL choice must eventually be driven by
this part/track context value. It must not be inferred from the language ID,
the current lyric, or the Note write-block flag.

The language-specific method itself performs the per-segment Note updates
and its surrounding-Note tail pass before returning the consumed count.
VSM then performs the cursor advancement described above. An Android
integration must preserve this order and must not advance the cursor a
second time if it consumes the returned cursor from the VSM bridge.

**Observed setter ordering and guards**

For the Japanese manager's per-segment loop, each consumed segment is
handled in this order:

- compare the segment syllable with the current Note lyric and call the
  lyric setter only when they differ;
- read the Note phoneme-write gate; when blocked, skip that phoneme write;
- otherwise compare phoneme text, validity, and Note language ID with the
  manager language ID; skip the phoneme setter only when all three already
  match, otherwise call the phoneme setter;
- increment the consumed-Note count and advance the same-key cursor.

After that loop, the manager performs its separate tail pass using the
context-mode value. Its Note phoneme writes are independently guarded by
the Japanese nasal-alias test, Note language ID, the write-block gate, and
the existing phoneme text/validity state.

**ABI boundary retained**

This establishes the call ordering and mode-value source, not a portable
native object layout or a safe JNI signature. The current Android
G2paSyllableSegArrayPlanner and
G2paJapaneseNasalTailUpdatePlanner remain read-only plans. They do not
invoke the VSM setters, create adapter objects, or mutate Note state.

### Correction: IMidiTrack interface vtable is not the concrete MidiTrack dispatch table

The VSM G2P ABI report from workflow run
[47522306681](https://github.com/Kmj130830/VEA/actions/runs/47522306681)
dumped the RTTI-labelled IMidiTrack interface vftable at
`0x18035A280`. All 26 inspected entries, including `+0xC0`, point to
`_purecall` at `0x1802C021C`. This table is an abstract interface
dispatch declaration and must not be treated as the live method table
for the concrete track object.

`FUN_180120800` first obtains the owner at the G2PAMidiPart adapter's
`+0x28` field and applies `__RTDynamicCast` from VSMObject to the
concrete `Yamaha::VOCALOID::VSM::MidiTrack` type. Its `+0xC0` call is
made through the vptr of that successful concrete cast result, not
through the `IMidiTrack` interface table above.

Consequently, the interface-slot dump does not identify the live method.
The RTTI scan in Ghidra workflow run
[47522657289](https://github.com/Kmj130830/VEA/actions/runs/47522657289)
found three vftables associated with the concrete MidiTrack TypeDescriptor.
The main MidiTrack candidate is the table at `0x1803631E0`; its slot
`+0xC0` points to `FUN_18011D610` at `0x18011D610`. The other two candidate tables route that slot to an adjusted helper
at `0x18012065C` and the Panpot `maxValue` wrapper at
`0x180120394`, respectively. Their `+0xC0` entries do not match the
string-key getter observed on the main MidiTrack candidate.

`FUN_18011D610` returns a pointer to the string data stored in the
MidiTrack object at `+0x228`. When the string capacity at `+0x240` is
greater than 7, it dereferences the first field at `+0x228` to return
the heap-backed character buffer; otherwise it returns the inline
small-string buffer. The function therefore returns a string key, not
the one-byte tail mode itself. The property name is now established as `voiceBankID` by the run #14
decompilation. `VIS_VSM_WIVSMMidiTrack_voiceBankID` at
`0x180026CB0` dispatches through Track vtable slot `+0xC0`. The primary
concrete MidiTrack vftable at `0x1803631E0` maps that same slot to
`FUN_18011D610`, which returns the string member at `MidiTrack +0x228`
(heap-backed when capacity at `+0x240` exceeds 7; otherwise inline SSO).
The name, dispatch slot, and returned member therefore line up exactly:
`MidiTrack +0x228` is the `voiceBankID` string.

The `setVoiceBank` path independently corroborates this: its implementation
`FUN_18011D680` extracts a string from the supplied VoiceBank interface
through slot `+0x10`, compares it with the current `MidiTrack +0x228`
string, and on a difference runs the voice-bank update helpers
`FUN_18011DBE0` and `FUN_18011DF90`. The lower-level setter wrapper
`VIS_VSM_WIVSMMidiTrack_setVoiceBankID` dispatches through slot `+0x138`,
whose primary-vtable target is `FUN_18011D930`; that target body still
needs a focused decompilation.

Consequently, the context-mode chain in `FUN_180120800` is keyed by the
current track `voiceBankID`, not by the track display name or voice name.

The caller-side mode contract is unchanged: the Japanese manager
branches on the byte passed by VSM, using zero for contextual lookup
and nonzero for the fixed nasal path. `FUN_180120800` returns `1` when
its lookup chain is unavailable. The normal mode byte is obtained only
after the PhonemeService string-key lookup, through the returned object's
`+0x100` virtual method.

### MidiTrack voice-property export inventory correction

The VSM G2P ABI report from Ghidra workflow run
[47522978742](https://github.com/Kmj130830/VEA/actions/runs/47522978742)
also inventories the exported MidiTrack property wrappers. It confirms:

| Exported wrapper | Address | Current evidence |
|---|---:|---|
| `name` | `0x180024FF0` | Dispatches through the concrete Track vtable at `+0x38` |
| `voiceName` | `0x180026BF0` | Dispatches through the supplied Track vtable at `+0x118` |
| `secondaryVoiceName` | `0x180026C50` | Calls Track vtable `+0x120` → `FUN_18011DBC0`, member `+0x2B0` |
| `voiceBankID` | `0x180026CB0` | Calls Track vtable `+0xC0`, which returns the string at `MidiTrack +0x228` |
| `secondaryVoiceBankID` | `0x180026D10` | Calls Track vtable `+0xC8` → `FUN_18011D630`, member `+0x248` |
| `setVoiceBank` | `0x180026EC0` | Calls `FUN_18011D680` after the Track RTTI check |
| `setVoiceBankID` | `0x180026F70` | Calls Track vtable `+0x138` → `FUN_18011D930` → `FUN_18011DBE0` |
| `setSecondaryVoiceBankID` | `0x180026FD0` | Calls Track vtable `+0x140` → `FUN_18011D960` → `FUN_18011DE10` |

No `VIS_VSM_WIVSMMidiTrack_voiceBank` getter export was found in the
run #12 inventory. The string `VIS_VSM_WIVSMMidiTrack_voiceBank` appears
as a data label in the module, which is not equivalent to an exported
getter function. The separate `voiceBankID` export is the getter matched
to `+0xC0` and `MidiTrack +0x228`, as established by run #14 below.


### Confirmed G2PA context lookup key: MidiTrack voiceBankID

Ghidra workflow run [47525929197](https://github.com/Kmj130830/VEA/actions/runs/47525929197)
resolves the ambiguous string getter used by `FUN_180120800`:

1. The exported `VIS_VSM_WIVSMMidiTrack_voiceBankID` wrapper
   (`0x180026CB0`) performs the Track RTTI check and invokes virtual
   slot `+0xC0`.
2. The concrete primary `MidiTrack` vftable at `0x1803631E0` maps
   slot `+0xC0` to `FUN_18011D610` (`0x18011D610`).
3. `FUN_18011D610` returns the std::wstring-like member stored at
   `MidiTrack +0x228`, using capacity at `+0x240` to select its heap
   pointer or inline small-string buffer.
4. The exported `setVoiceBank` wrapper calls `FUN_18011D680`. That
   function extracts the supplied bank string through its interface
   slot `+0x10`, compares it against the current member at `+0x228`,
   and performs bank update helpers when the IDs differ.
5. The lower-level `setVoiceBankID` wrapper invokes Track slot
   `+0x138`, whose concrete target is `FUN_18011D930`; this calls
   `FUN_18011DBE0` with flags `0xF` to write the primary ID, refresh
   its G2PA mode cache, create the undo command and invalidate attached
   parts through `FUN_18011D260`.
6. The `setSecondaryVoiceBankID` wrapper invokes slot `+0x140`,
   target `FUN_18011D960`, which calls `FUN_18011DE10` with flags
   `0xF`. That helper writes `track +0x248`, creates an
   `UpdateSecondaryVoiceBankIDCommand`, and invalidates attached parts.
7. The `setVoiceTypeID` wrapper invokes slot `+0x148`, target
   `FUN_18011D990`, which calls `FUN_18011DF90` with flags `0xF`;
   that helper writes the independent type-ID member at `track +0x268`.

This closes the key-name ambiguity in the tail context source: the
one-byte contextual/fixed-nasal mode is looked up using the active
track `voiceBankID`. The mode byte still comes from the returned
lookup object virtual method `+0x100`; this evidence does not yet
establish its per-bank values or make native VSM calls portable to JNI.

The run #15 wrapper trace ([Ghidra artifact](https://github.com/Kmj130830/VEA/actions/runs/47526097979)) confirms the independent secondary properties:

- `secondaryVoiceBankID` at `0x180026D10` calls Track slot `+0xC8`.
  The primary concrete vtable maps this to `FUN_18011D630`, which
  returns the string member at `MidiTrack +0x248` (capacity at `+0x260`).
- `secondaryVoiceName` at `0x180026C50` calls Track slot `+0x120`,
  mapped to `FUN_18011DBC0`.
- `voiceTypeID` at `0x180026D70` calls Track slot `+0xD0`,
  mapped to `FUN_18011D650`.
- `setSecondaryVoiceBankID` at `0x180026FD0` calls slot `+0x140`;
  `setVoiceTypeID` at `0x180027030` calls slot `+0x148`.

The expanded run #16 trace includes the primary ID setter, voice-name
accessors, and the VoiceBank update helpers. The `voiceBankID` lookup
key used by `FUN_180120800` remains distinct from the secondary ID.


### Primary voice-bank ID setter and mode-cache refresh

The #16 Ghidra report
([workflow](https://github.com/Kmj130830/VEA/actions/runs/47526375451))
decompiles the concrete write path:

1. `VIS_VSM_WIVSMMidiTrack_setVoiceBankID` dispatches through slot
   `+0x138` to `FUN_18011D930`.
2. `FUN_18011D930` calls `FUN_18011DBE0(track, newId, 0xF)` and stores
   the returned status in `track +0x18`.
3. With the `0xF` flags, `FUN_18011DBE0` creates an
   `UpdateVoiceBankIDCommand` containing the previous string at
   `track +0x228`, writes the new ID to that same member, and refreshes
   the G2PA context-dependent state by resolving the PhonemeService
   entry using the new `voiceBankID`. The returned object `+0x100` mode
   is encoded into the track cache fields at `+0x1BC` and `+0x1C0`.
4. It then calls `FUN_18011D260` for the track update and queues the
   corresponding command/notification when requested by the flags.

`FUN_18011D680`, reached by the higher-level `setVoiceBank` API, obtains
its ID from the VoiceBank interface slot `+0x10` and its voice-type ID
from slot `+0x68`. When the primary bank ID differs, it invokes both
the primary bank-ID update (`FUN_18011DBE0`) and voice-type update
(`FUN_18011DF90`). It also checks whether the current secondary bank ID
(`track +0x248`) is compatible with the new primary bank. The check is
only performed when the secondary-ID string is non-empty; if the
VoiceBank lookup object rejects the primary/secondary pair, the code
calls `FUN_18011DE10` with the empty string and flags `0xF`, clearing
the secondary ID through the normal command/update path.

The voice-type setter is separate: `VIS_VSM_WIVSMMidiTrack_setVoiceTypeID`
dispatches through slot `+0x148` to `FUN_18011D990`, which calls
`FUN_18011DF90(track, newTypeId, 0xF)`. That helper stores the type ID
string at `track +0x268`, creates an `UpdateVoiceTypeIDCommand` with the
previous value, and performs the track update. The primary bank ID,
secondary bank ID, and voice-type ID are therefore three independent
track properties.

The secondary accessors use independent members:

| Track property | Getter slot / target | Member |
|---|---|---:|
| `voiceBankID` | `+0xC0` / `FUN_18011D610` | `+0x228` (capacity `+0x240`) |
| `secondaryVoiceBankID` | `+0xC8` / `FUN_18011D630` | `+0x248` (capacity `+0x260`) |
| `voiceTypeID` | `+0xD0` / `FUN_18011D650` | `+0x268` (capacity `+0x280`) |
| `voiceName` | `+0x118` / `FUN_18011DBA0` | `+0x290` (capacity `+0x2A8`) |
| `secondaryVoiceName` | `+0x120` / `FUN_18011DBC0` | `+0x2B0` (capacity `+0x2C8`) |

This remains static Windows AMD64 evidence. The `0xF` setter flags and
the observed command/update sequence are useful for reproducing the
behavior, but the native C++ object pointers and calling convention
must not be passed directly through JNI without a dedicated safe bridge.


### Secondary voice-bank setter confirmation

Ghidra workflow run [47526653581](https://github.com/Kmj130830/VEA/actions/runs/47526653581)
confirms the secondary-ID mutation path. The exported setter
`VIS_VSM_WIVSMMidiTrack_setSecondaryVoiceBankID` calls the primary
MidiTrack vtable slot `+0x140`, implemented by `FUN_18011D960`.
That wrapper passes flags `0xF` to `FUN_18011DE10`, which:

- creates `MidiTrack::UpdateSecondaryVoiceBankIDCommand` with the
  previous string at `track +0x248` when undo-command recording is enabled;
- writes the new secondary ID into `track +0x248`;
- invokes `FUN_18011D260` to invalidate/update the track’s attached parts;
- queues the track command/notification according to the supplied flags.

`FUN_18011D260` walks the MidiTrack part collection, marks each concrete
MidiPart update flag at `+0x88`, writes its invalidation marker at `+0x80`,
and calls `FUN_180129090` for that part. It is therefore a per-part
refresh/invalidation pass, not merely a string setter.

The run #16/#17 target list did not resolve a
`VIS_VSM_WIVSMMidiTrack_setVoiceName` function, although the
`voiceName` getter is present. This is recorded as “no matching setter
export resolved in the supplied VSM.dll”, not as proof that no internal
voice-name mutation path exists.


### PhonemeService context-provider member and constructor boundary

Ghidra workflow run [47526946621](https://github.com/Kmj130830/VEA/actions/runs/47526946621)
resolves the ownership path used before the voice-bank-ID context lookup:

- `FUN_180120AD0` starts from the G2P adapter owner, RTTI-casts the
  owning VSM object to `MidiTrack`, follows its parent/owner virtual
  call to a concrete `Sequence`, then calls `Sequence` vtable slot
  `+0xA8` and RTTI-casts the result from `IPhonemeService` to the
  concrete `PhonemeService`.
- The primary `PhonemeService` vftable is at `0x18035A6C0`. Its slot
  `+0xA0` maps to `FUN_180034910`.
- The concrete PhonemeService constructor is `FUN_180032600`. It
  initializes the first object pointer at `+0x00` to that vftable and
  copies its second constructor argument into member `+0x10`.
- `FUN_180120800`, `FUN_1801208B0`, `FUN_180120960`, and
  `FUN_180120A20` all read that member at `PhonemeService +0x10` and
  invoke its vtable slot `+0xA0` before performing the bank-ID lookup.

Ghidra workflow run [47527514625](https://github.com/Kmj130830/VEA/actions/runs/47527514625)
adds the direct caller of `FUN_180032600` and identifies this constructor
argument precisely: the caller is the concrete `SequenceManager`
constructor `FUN_180039A80`, and it calls
`FUN_180032600(newPhonemeService, param_1)`. Thus the member at
`PhonemeService +0x10` is a pointer back to the owning `SequenceManager`.

Important vtable distinction: the `+0xA0` call in `FUN_180120800` is
dispatched through this `SequenceManager` object stored at
`PhonemeService +0x10`; it is not a call through the PhonemeService
vftable at `0x18035A6C0`. The latter also has its own independent `+0xA0`
entry, `FUN_180034910`. That method calls an argument object virtual
`+0x2A0` then PhonemeService virtual `+0x98`, so it must not be confused
with the context-provider acquisition in `FUN_180120800`.

Therefore the mode lookup chain is now:

`MidiTrack.voiceBankID` → `PhonemeService +0x10` (owning `SequenceManager`)
→ `SequenceManager` vtable `+0xA0` → returned provider object
→ provider vtable `+0x50(voiceBankID)` → returned bank context object
→ context vtable `+0x100()` → one-byte Japanese tail mode.

The SequenceManager owner-flow report from workflow run
[47525929213](https://github.com/Kmj130830/VEA/actions/runs/47525929213)
and focused Ghidra runs [47527817983](https://github.com/Kmj130830/VEA/actions/runs/47527817983),
[47528102586](https://github.com/Kmj130830/VEA/actions/runs/47528102586),
and [47528758893](https://github.com/Kmj130830/VEA/actions/runs/47528758893)
resolve the concrete vftable at `0x18035B358`. The relevant entries are:

| SequenceManager vtable slot | Target | Behavior |
|---|---|---|
| `+0xA0` (20) | `FUN_18003B350` | Returns `*(this +0x140)`; `databaseManager()` getter |
| `+0xA8` (21) | `FUN_18003B580` | Returns `*(this +0x4C0)`; PhonemeService getter |
| `+0xB0` (22) | `FUN_18003B360` | Writes `param_2` to `this +0x140`; `setDatabaseManager()` setter |
| `+0xB8` (23) | `FUN_18003B370` | Returns `*(this +0x148)` |

The `+0xA0` getter is the exact virtual target invoked by
`FUN_180120800` through the SequenceManager pointer stored at
`PhonemeService +0x10`. Its semantic identity is established by the
public wrapper names and dispatch targets:
`VIS_VSM_WIVSMMSequenceManager_databaseManager` (`0x180030C10`)
calls slot `+0xA0`, while
`VIS_VSM_WIVSMMSequenceManager_setDatabaseManager` (`0x180030C60`)
calls slot `+0xB0`. The concrete slot bodies respectively return
`this +0x140` and store `param_2` at `this +0x140`. This proves that
the member is exposed as the SequenceManager `databaseManager` property;
it does not, by itself, establish the concrete RTTI type of the pointed-to
object.

The G2PA context path is consequently:

`PhonemeService +0x10` → SequenceManager slot `+0xA0`
(`databaseManager()`) → returned object's slot `+0x50(voiceBankID)`
→ bank context object's slot `+0x100()` → one-byte Japanese tail mode.

The exact call chain is recovered in `FUN_180120800`. The returned
bank-context object is queried by additional sibling helpers as well:
`FUN_1801208B0` calls its slot `+0x50()`,
`FUN_180120960` calls slot `+0x58(value)`, and
`FUN_180120A20` calls slot `+0x48()`. These return opaque 64-bit values
in the recovered wrappers; their semantics are not assigned here.

Ghidra run #25 also scanned indirect callsites for slot `+0xB0`. Most
offset-only matches belong to unrelated vtables and must not be treated
as SequenceManager callers. The definitive match is the public
`setDatabaseManager` wrapper at `0x180030C60`. Its RTTI check validates
the wrapper's `this` object as a SequenceManager, then passes the
non-null second argument to SequenceManager slot `+0xB0`. It does not
RTTI-check that second argument. The concrete type and vtable of the
object stored at `SequenceManager +0x140`, including the implementation
of its slot `+0x50`, remain unresolved.

The SequenceManager TypeDescriptor begins at `0x1803F93C8`; the
comparison operand used by the wrappers is `0x1803F93D0`
(TypeDescriptor `+0x8`), and its decorated class name begins at
`0x1803F93D8`. It is not a DatabaseManager RTTI name pointer.

This is a VSM.dll static-analysis result only; the object pointer remains
process-local and must not be treated as an Android/JNI-stable handle.


### Cross-DLL match: VSM DatabaseManager path and VDM voicebank classes

The full Editor-package analysis from workflow
[47529140234](https://github.com/Kmj130830/VEA/actions/runs/47529140234)
includes both `VSM.dll` and `VDM.dll`. Their virtual-call contracts
line up across the boundary:

| VSM call site | Required operation | VDM concrete target |
|---|---|---|
| `FUN_180120800`: returned DB object `+0x50(voiceBankID)` | Find a bank from the track's ID | `VDM5::DatabaseManager` vtable `+0x50`, target `0x180006EC0` |
| `FUN_180120800`: returned bank object `+0x100()` | Return the one-byte tail-mode value | `VDM5::VoiceBank` vtable `+0x100`, target `0x1800EB6F0` |
| `FUN_1801208B0`: returned bank object `+0x50()` | Return a count | `VDM5::VoiceBank` vtable `+0x50`, target `0x1800EB410` |
| `FUN_180120960`: returned bank object `+0x58(index)` | Read an indexed value | `VDM5::VoiceBank` vtable `+0x58`, target `0x1800EB430` |
| `FUN_180120A20`: returned bank object `+0x48()` | Return a 32-bit property | `VDM5::VoiceBank` vtable `+0x48`, target `0x1800EB400` |

The VDM RTTI scan of the supplied `VDM.dll` was rerun in
[workflow 47536292563](https://github.com/Kmj130830/VEA/actions/runs/47536292563).
The generated `VDM_VOICEBANK.md` report recovers one concrete COL and
vtable for each class:

- `VDM5::DatabaseManager` TypeDescriptor at `0x180187368`, COL at
  `0x18015EBE0`, and concrete vtable at `0x18015C3F0`.
  Its vtable slot index 10 (byte offset `+0x50`) points to
  `0x180006EC0`, prototype
  `longlong FUN_180006EC0(longlong this, wchar_t *voiceBankID)`.
  The implementation searches its two bank collections, compares each
  candidate's stored identifier string against the key, and returns
  the matching VoiceBank pointer or null.
- `VDM5::VoiceBank` TypeDescriptor at `0x180187AF0`, COL at
  `0x18015FCE8`, and concrete vtable at `0x18015E070`.
  Its vtable slot index 32 (byte offset `+0x100`) points to
  `0x1800EB6F0`, prototype
  `bool FUN_1800EB6F0(longlong this)`; it compares the signed 32-bit
  Major component at `+0x30` against `6` and returns the predicate.
- Its public semantic name is AI classification: export
  `VDM_VoiceBank_isAi` at `0x1800068A0` invokes the same VoiceBank
  vtable slot `+0x100`. Thus the boolean consumed by VSM's G2PA tail
  path is the VDM `isAi` result: false for major versions below six,
  true for major versions six and later.
- The field at `+0x30` is the first component (major) of the VoiceBank
  version tuple, not an unnamed mode flag. Public export
  `VDM_VoiceBank_version` at `0x180006630` calls VoiceBank vtable
  slot `+0x20`; the concrete target `0x1800EB370` copies the 8 bytes
  at `+0x30` and the 4 bytes at `+0x38` into three consecutive
  32-bit output components. The tuple is therefore
  `(major, minor, revision)` at offsets `+0x30`, `+0x34`, and
  `+0x38`.
- Constructor `0x1800EB0E0` initializes all three version components
  to `-1`. VDM has two ways to populate the same tuple:
  - The V7 manifest path parses the nested `Version` value as three
    dot-separated decimal components. `FUN_1800D78D0` parses the
    version text; `FUN_1800D9640` validates the
    `vocaloid/7/voice-bank-manifest.v1` document; and
    `FUN_1800D9340` reads and parses the manifest file.
  - `FUN_1800E4140` resolves the `.vmanifest` file beside the
    V7 bank's model files. On successful parse it calls
    `FUN_1800DAC00(parsedManifest, voiceBank)`. This copier validates
    the three parsed components as nonnegative, writes the packed
    Major/Minor pair to VoiceBank `+0x30`, and writes Revision to
    VoiceBank `+0x38`. The offsets match the public
    `VDM_VoiceBank_version` tuple.
  - The separate legacy/registry path, `FUN_1800DFA70`, opens a
    Registry subkey named `Version` and reads `Major`,
    `Minor`, and `Revision` using
    `RegQueryValueExW`; it stores those values at the same VoiceBank
    offsets. Its callers include `FUN_1800E5370`.
- Therefore the Megpoid V7 manifest version is not merely a display label:
  the VDM V7 manifest path parses `Version="7.0.0"` and copies
  `(7, 0, 0)` into the VoiceBank version tuple. The VoiceBank
  `+0x100`/`VDM_VoiceBank_isAi` predicate then returns true
  when the signed Major component at `+0x30` is at least six.
- Its other methods used by the VSM helpers read the scalar at
  `+0x164` and the integer array spanning `+0x168` to `+0x170`.

The VDM factory path is also present in this package:
`VDM_createDatabaseManager` (`0x180005D60`) and
`CreateDatabaseManager` (`0x18000BCF0`) both route through
`FUN_18000BE40`. That factory locks the VDM manager registry returned
by `FUN_18000BD30`, checks for an existing manager by the supplied
database path, and otherwise constructs a new
`VDM5::DatabaseManager` through `FUN_18000C2F0`. It registers the
new object in the shared manager list and returns the object pointer
from `VDM_createDatabaseManager`. The alternate
`CreateDatabaseManager` wrapper invokes the same factory but discards
its return value.

Export `HasDatabaseManager` (`0x180005DC0`) checks whether a supplied
pointer is present in that same registry. This provides a public VDM
identity check for a manager pointer, but it is not called by the VSM
setter wrapper: VSM's setter RTTI-checks its own `SequenceManager`
receiver and passes the second argument through to slot `+0xB0`.

This is a strong ABI-level match: VSM calls DatabaseManager slot
`+0x50` with a voiceBankID and then calls the returned object's
VoiceBank-compatible slots `+0x48`, `+0x50`, `+0x58`, and
`+0x100`; the bundled VDM implementation supplies exactly those
signatures and data-access patterns. It makes
`VDM5::DatabaseManager → VDM5::VoiceBank` the leading concrete
implementation for the VSM `+0x140` dependency.

The remaining proof boundary is the host-side wiring: the supplied
binary package does not yet provide a recovered call site that takes
the object returned by `VDM_createDatabaseManager` and passes it to
`VIS_VSM_WIVSMMSequenceManager_setDatabaseManager`. Until that link is
traced, describe the VDM implementation as the ABI-matched concrete
candidate rather than a runtime-confirmed assignment.

The uploaded `Editor.zip` analysis covers 11 PE modules. Its VSM and
VDM import tables have no direct dependency on each other, so their
cross-DLL connection is not established by static imports. The included
`VOCALOID7.exe` is a small .NET apphost-style launcher (254,728 bytes)
that names `VOCALOID7.dll`; that named main assembly is not among the
11 extracted modules. The only separately identified managed assembly
in this archive is `UriTemplate.Core.dll`. Consequently the relevant
host-side wiring code is outside the currently supplied module set.
This import-table observation does not rule out dynamic loading; it
only records that the required host call site is not present in the
analyzed package subset. The boolean at VoiceBank `+0x100` is the raw mode byte consumed
by VSM: `1` when the signed major version is at least six, otherwise
`0`. The VSM fallback remains `1` when the manager or bank lookup
fails.

### Android-side voiceBankID version-resolution seam

The pure G2PA planner accepts the active track `voiceBankId` and an
injected `G2paJapaneseVoiceBankVersionProvider`. The native rule is
`majorVersion >= 6 ? 1 : 0`; raw byte `1` selects the fixed nasal tail,
and raw byte `0` selects contextual next-Note lookup. A missing track,
provider, or bank entry retains VSM fallback byte `1`.

The app-side implementation now includes `VdmVoiceBankManifestReader`,
which reads only the V7 `Format` and `[[VoiceBank]]` section, extracts
`BankName` and the three numeric components in `Version`, and rejects
malformed, negative, fractional, or out-of-range values. The parser is
tested against the supplied Megpoid manifest's `7.0.0` form, including
section boundaries and invalid inputs.

`MegpoidV7PackageInstaller` now extracts or copies the exact
`BEAF64G3DYXLRECA.vmanifest` alongside the five model files, checks its
SHA-256 before parsing, and includes the parsed manifest in
`InstalledPackage`. Its `g2paVoiceBankVersionProvider()` binds the
already verified manifest to the G2PA provider interface; only the known
VEA bank ID, manifest ComponentID, and manifest BankName resolve to
`Version.Major`. Unknown IDs return null. The provider does not re-read
Android storage and the planner/resolver remain pure.

`VocaloidAiEngineAdapter.withInstalledMegpoid(installedPackage)` now
constructs the synthesis adapter with that verified provider.
`planJapaneseNasalTailUpdates(track, cursorNotes, range, managerLanguageId)`
forwards the actual track `singerId` into the planner. Unit tests exercise
the complete installed-package → provider → engine-adapter → G2PA-plan
path: Megpoid V7 major 7 produces fixed `N\\`, a major-5 test fixture
produces contextual `N'`, and an unknown bank ID follows VSM fallback
byte 1. Cursor ranges and manager language remain explicit inputs from
the segmentation owner; the helper does not fabricate native cursor state.

The tail update record now also carries the concrete Note write
metadata recovered from the Japanese manager callsite:
`phonemesValid = true` and `languageId = managerLanguageId`. In
`FUN_1800062D0`, the Japanese G2PA manager passes a one-byte value of
`1` and the manager's language ID to the Note adapter setter together
with the phoneme string. This matches the VSM write helper's stores to
Note `+0xC8` and `+0xCC`. The planner mirrors the native skip condition:
it omits a write only when the current phoneme text already matches, the
validity byte is set, and the Note language ID equals the manager language
ID. A mismatched current language ID is not a reason to skip; the native
manager writes the target phoneme string and updates Note `+0xCC` to the
active manager language. Tests cover this same-text/language-mismatch case.
The Japanese adapter's option word `0x0F` and 16-bit mode `0x26` are
also preserved in the update record.

This connects the bundled AI Megpoid manifest to the app-side G2PA
decision path. It does not yet prove that the host-side VSM
`SequenceManager.setDatabaseManager` call is wired to the VDM manager,
nor does it make VSM's native helper callable from Android. The adapter
method is an executable planning seam, not a completed native G2P or
audio-render path.

### Megpoid package version metadata and Android install path

The supplied archive contains
`BEAF64G3DYXLRECA.vmanifest` with:
`Format="vocaloid/7/voice-bank-manifest.v1"`,
`[VoiceBank] BankName="AI_Megpoid"`, and
`Version="7.0.0"`. The VDM call path is now traced end to end:
`FUN_1800E4140` finds the manifest, `FUN_1800D9340` reads it,
`FUN_1800D9640` validates/parses the V7 format,
`FUN_1800D78D0` converts the version string to three integers, and
`FUN_1800DAC00` copies those integers to the destination VoiceBank
version fields. The manifest's `7.0.0` therefore becomes the exact
numeric tuple `(7, 0, 0)` used by `VDM_VoiceBank_isAi`.

The Android installer now includes the manifest in both install paths:
the user-selected archive path extracts and hash-verifies it, while
`installBundled` copies it from the generated APK asset directory.
The Gradle `prepareMegpoidModelAssets` task now bundles the manifest
beside the five model assets. The manifest is SHA-256 pinned to
`133ae9efc140ecbadbf708c6a9a439d5fd4d34aa5032e74836b2f1099f23257a`
and is limited to 1 MiB before parsing.

This closes the metadata gap for the bundled Megpoid bank. The host-side
assignment of a VDM DatabaseManager instance into VSM SequenceManager
member `+0x140` remains a separate unresolved ABI/runtime handoff.


### SequenceManager wrapper RTTI check clarified

The corrected RTTI scan was rerun successfully in Ghidra workflows
[47529880765](https://github.com/Kmj130830/VEA/actions/runs/47529880765)
and
[47529880789](https://github.com/Kmj130830/VEA/actions/runs/47529880789).
The generated report resolves the comparison operand
`0x1803F93D0` back to TypeDescriptor `0x1803F93C8`, reads the
decorated SequenceManager name at `0x1803F93D8`, and recovers the
single matching COL and vftable at `0x18035B358`. In that same
vtable scan, slot `+0xB0` resolves to `FUN_18003B360`, whose body
stores `param_2` at `this +0x140`.

The earlier x64 disassembly of
`VIS_VSM_WIVSMMSequenceManager_setDatabaseManager` shows:

- The wrapper saves incoming `RCX` (`this`) in `RBX`.
- It calls `__RTtypeid` while `RCX` still holds that saved object pointer.
- It compares the returned type-info name field against
  `0x1803F93D0`.
- Only after this comparison does it test the second argument in `RDI`
  and pass it to SequenceManager slot `+0xB0`.

Therefore the RTTI comparison validates the wrapper's `this` object,
not the `param_2` object. The comparison target corresponds to the
SequenceManager TypeDescriptor at `0x1803F93C8` plus `0x8`; the
decorated name is stored at `0x1803F93D8` and is
`.?AVSequenceManager@VSM@VOCALOID@Yamaha@@`. It does not identify the
concrete class stored in `SequenceManager +0x140`.

The confirmed facts are limited to the member accessors:

- SequenceManager slot `+0xA0`, `FUN_18003B350`, returns
  `*(this +0x140)`.
- SequenceManager slot `+0xB0`, `FUN_18003B360`, stores
  `param_2` at `this +0x140`.
- The exported wrapper names expose these as
  `databaseManager()` and `setDatabaseManager()`.

The SequenceManager constructor `FUN_180039A80` initializes
`param_1[0x28]` to null; this array slot is byte offset `+0x140`.
The same constructor separately allocates the PhonemeService and stores
it at `+0x4C0` via `FUN_180032600`. No DatabaseManager instance is
constructed or assigned to `+0x140` in this constructor path. A non-null
value must therefore be supplied later, through the exposed setter or
another owner-side assignment path.

The object held at `+0x140` is the API's DatabaseManager
member. Its ABI-compatible implementation in the supplied Editor
package is identified by the cross-DLL vtable match above. What remains
unproven is the host-side assignment that passes the VDM factory's
returned pointer to the VSM setter; the supplied Editor module subset
does not include a recovered call site for that handoff.
