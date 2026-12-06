# Android native renderer bridge (first porting slice)

This change adds a real Android ARM64 ELF shared library named libveavsm.so. It ports the VSM render callback's transport boundary, not the Yamaha AI inference implementation.

Evidence recovered from VSM.dll:
- The renderPartiallyAsync callback type is std::function<void(const unsigned int&, const double&, const unsigned __int64&, const float*, const float*)>.
- VSM exposes audio-buffer sample and sample-count accessors through its audio-buffer interfaces.
- Sequence sampling-rate accessors are exposed; the observed default context sample rate is 44,100 Hz.

Implemented in this slice:
- A stable C ABI describing the exact callback parameter types.
- A thread-safe capture object that copies both float planes and preserves each block's raw uint32, double, uint64 count and cumulative sample offset.
- A float32 IEEE WAV inspection writer that interleaves the two planes as channels 1 and 2; this packaging does not assert that the vendor planes are semantic left/right channels.
- Host-side tests for block collection, order preservation, sample-rate metadata, RIFF encoding, and interleaving.

Not implemented by this slice:
- The S5API inference/model execution path.
- The VSM sequence manager, observer dispatch, or Yamaha G2PA conversion.
- Loading .vtb2/.vpit/.vhnv/.vtmg into a compatible inference runtime.
- Exact interpretation of callback metadata and whether the two float planes represent left/right channels.

Do not treat the presence of libveavsm.so as proof that Megpoid V7 synthesis works. It is the first portable native boundary needed by the renderer port.


## Per-block metadata preservation

The native capture now retains the callback's scalar values with every pair of
float arrays. The metadata accessor returns the raw uint32 value, exact double
bit pattern, first-sample offset in the local capture and sample count. No
timestamp unit, stream identifier or channel meaning is assigned to those
fields. The host-side test verifies that metadata from adjacent blocks
survives capture unchanged and that an out-of-range block lookup fails.
