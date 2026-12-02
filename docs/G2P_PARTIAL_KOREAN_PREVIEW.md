# Partial Korean G2P preview

## Implemented stages

The Android project now exposes a clearly marked, preview-only Korean path
through `KoreanG2pPreviewEngine`:

1. The verified input normalization replaces U+30FC and U+2212 with ASCII
   hyphen-minus.
2. The Korean manager's exact token delimiters are applied: ASCII space,
   ideographic space, TAB and LF.
3. The 32 literal lexical replacements recovered from
   `G2PAManager_KOR.dll` `FUN_180007210` run in their original table order.
4. The recoverable, non-contextual portion of `FUN_180007390` builds
   independent `markerFlags (+0x18)` and `sourceFlags (+0x20)` arrays.
   It preserves marked hyphens, converts periods to word spaces, compacts
   repeated/edge spaces, and substitutes slash/unsupported characters with
   the native Hangul filler `아`.
5. The Hangul syllable tables and inter-syllable rules recovered from
   `FUN_180007f80` map the preprocessed text to phone-string groups using
   the `+0x18 markerFlags` plane. The `+0x20 sourceFlags` plane is retained
   separately for the next context stage.
6. The result is split into individual phone labels for inspection.

The preview can also consume an app-owned `VsmRenderSchedule` and return
note-scoped results preserving note ID, sample start, duration, sample rate,
and lyric. It does not modify the note's stored phoneme field or its timing.

## Explicit incompleteness

`FUN_180007390` is now represented only for its deterministic buffer and
flag behavior. Two context-sensitive portions remain unresolved: hyphen-run
coda transfer and the medial-ID `0x0c` rewrite. The preview reports these
rules when their input patterns occur instead of guessing a replacement.

`FUN_180008730` remains unported. It performs the ordered adjacent-syllable
rewrite pass using the separate `+0x20 sourceFlags` plane. The current preview
retains that plane for inspection but does not apply its native rule table.
Therefore the result is still incomplete and is not equivalent to the full
Yamaha Korean G2P manager.

## Reverse-engineering notes for the two missing stages

The successful static report shows that `FUN_180007390` is not a simple
normalizer:

- It allocates a mutable UTF-16 working string at state offset
  `+0x08`, plus two byte arrays at `+0x18` and `+0x20`, each indexed by
  the transformed UTF-16 code-unit position.
- The `+0x18` byte array is read by `FUN_180007f80` for special-hyphen
  and syllable handling. The separate `+0x20` array is read by
  `FUN_180008730` to gate adjacent-syllable rewrite rules.
- Its first scan treats hyphen and slash as control characters. It can
  replace source characters with Hangul filler `아` and writes flag values
  including 1 and 2 into the parallel arrays.
- It looks up the recovered internal syllable code for each character and
  applies context-sensitive changes using the initial/medial/final code
  fields.
- Later passes validate code points, remove or rewrite spaces, turn period
  markers into word spacing, mark hyphen positions in a separate flag array,
  and compact duplicate/edge spaces.

The next stage, `FUN_180008730`, copies the transformed string and uses the
same internal Hangul lookup tables to inspect adjacent syllable codes. It
rewrites consonant/vowel combinations by calling `FUN_180008660`, including
special rules gated by the source flag array. The function is a sizeable
ordered rule set; its numeric internal IDs should not be renamed to phoneme
labels until the referenced tables and each branch's data flow are mapped.

Android now represents the intermediate UTF-16 text and both flag
planes together in `KoreanG2pPreprocessingState`. Tests verify that:
- a hyphen gets `markerFlags=1` while `sourceFlags` remains zero;
- unsupported characters and slash become filler `아` with
  `sourceFlags=1`;
- periods become spaces and duplicate/edge spaces are compacted with both
  arrays kept index-aligned;
- the final syllable mapper consumes only the `+0x18 markerFlags` plane.

The medial-0x0c rewrite is deliberately not applied, and hyphen-run transfer
is flagged as unresolved. A full port still needs the ordered
`FUN_180008730` adjacent-syllable rule table and differential comparison
against authorized native reference strings before production G2P can be
enabled.

## Model-category compatibility

The preview reports every phone label that maps to fallback category 13 in
the currently recovered static S5API phone-category table. For example, the
Korean final mapper can produce labels such as `gp`; the current static
category inventory does not list that spelling. The actual per-render
category map and its language-specific configuration still need to be
verified.

Consequently, preview output is not fed automatically into the Megpoid
feature builder. The caller must first review ignored characters and fallback
labels, and the active S5API category map must be confirmed compatible.
Note-to-phone timing remains a separate alignment step; the equal-sample
subdivision used by the explicit-phoneme aligner is only a temporary
heuristic, not Yamaha G2P timing.

## Android API

- `KoreanG2pPreviewEngine.preview(lyric)` returns a single diagnostic result.
- `KoreanG2pPreviewEngine.previewSchedule(schedule, "Korean")` returns
  note-scoped diagnostic results.
- `PreparedMegpoidRuntime.previewKoreanG2p(schedule, language)` exposes the
  same operation from a prepared model package.

Every result carries `isComplete = false`, the preprocessed UTF-16
text, both independent flag arrays and any unresolved preprocessing rules.
The engine remains unavailable for production synthesis until the remaining
Korean context transforms, active feature descriptor, acoustic forward graph
and audio output path are implemented and validated.
