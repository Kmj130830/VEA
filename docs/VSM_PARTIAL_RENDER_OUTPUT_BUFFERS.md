# VSM partial-render callback output-buffer contract

Date: 2026-12-07

## Scope

This note follows the values built by the two request-preparation branches
inside VSM `FUN_180074A30` and the exact arguments passed into the callback
`std::function`. It is static analysis of the supplied VSM/VAE modules;
neither DLL was executed.

The key finding is that the VSM callback's two float-pointer arguments
are not independent buffers at this callsite. For both request-preparation
branches, the callback copies the same `std::vector<float>` begin pointer
into both pointer variables before invoking the callback.

## Callback request selection

`FUN_180074A30` chooses the builder using the shared render-context byte
at `renderContext + 0x7D`:

- If the byte is zero, and the partial-render session's descriptor pointer
  at `session + 0x48` is non-null, it calls `FUN_18006A0D0`.
- If the byte is nonzero, it calls `FUN_18008CC10`.

Both builders receive an output address for a three-qword result. The
callback moves those three qwords into local variables:

| Local | Meaning established by later arithmetic |
|---|---|
| `local_78` | begin pointer |
| `pvStack_70` | end pointer |
| `local_68` | capacity/end-of-allocation pointer |

The callback computes the element count as
`(end - begin) / sizeof(float)`. This identifies the returned result as
a `std::vector<float>`-shaped buffer descriptor at this call boundary.
The callback only invokes the supplied function object when begin and end
differ. When the session state byte at `session + 0x40` is set to 1, it
takes the cleanup path rather than invoking the function object.

## Exact callback arguments and pointer aliasing

Immediately before the callback invocation, `FUN_180074A30` performs:

```cpp
local_90 = local_78; // first float pointer
local_88 = local_78; // second float pointer
local_80 = (end - begin) / sizeof(float);

callback(metadataU32, metadataF64, local_80, local_90, local_88);
```

The actual Win64 call sequence passes addresses of the two local pointer
variables as the final two stack arguments. The callback ABI is:

```cpp
void(
    const uint32_t& metadataU32,
    const double& metadataF64,
    const uint64_t& elementCount,
    float* planeA,
    float* planeB
);
```

At this VSM invocation site, `planeA == planeB == local_78`: both
arguments point to the same first element of the same float vector. VAE's
`FUN_1800650C0` dereferences the two pointer temporaries and passes the
resulting pointers to `FUN_1800630B0`, which separately copies
`elementCount * 4` bytes from each pointer into two owned buffers.

Therefore, for this call path, VAE receives two separate owned copies of
the same float sequence. This is positive evidence against treating the
two callback arguments as independent left/right channels. Their eventual
consumer semantics are still unknown.

The scalar metadata remains opaque:
- `metadataU32` is forwarded from the callback's earlier scalar argument
  (the async adapter's request source at `+0x10`).
- `metadataF64` is forwarded from the adapter's 64-bit floating-point
  request value (request source at `+0x08`).
- `elementCount` is the number of float elements in the returned vector,
  not a byte count.

## First builder: `FUN_18006A0D0`

The first builder takes the partial-render descriptor, an output triple,
the session/request context and a frame-range descriptor. It first validates
the descriptor through a virtual method at `+0x60`; invalid or unavailable
inputs produce an all-zero output triple.

It calls `FUN_18006F500` to prepare the VSM event records used by the
render request. In the 44.1 kHz branch, the builder processes those records
through the selected VSM voice-engine interface:

- The per-block output buffer is 0x200 bytes.
- The interface call is through voice-engine vtable offset `+0x78`.
- The block-size argument is `0x100` (256 samples).
- The returned short samples are converted into float values using
  `int16 / 32767.0f` before being appended to the returned float vector.

This matches the separately documented VSM 44.1 kHz / 256-sample /
16-bit-width boundary. It does not, by itself, establish that this branch
uses the AI Megpoid S5API forward graph. The exact mapping from this
voice-engine interface to the 28 S5API exports remains unresolved.

For sample rates other than the explicit `0xAC44` branch, this function
does not establish a populated output vector in the inspected path.

## Additional detail: 44.1 kHz conversion path and empty-result guards

The 44.1 kHz branch condition is an exact integer comparison against
`0xAC44` in the selected render options object. It is not an inferred
default. In this branch, the output vector is initialized by
`FUN_180062AB0`; each source event/chunk record is processed in the
`FUN_18006F500` result list; and each voice-engine call receives:

- a freshly allocated and zeroed 0x200-byte temporary output area;
- an initial sample-count value of `0x100` (256);
- the voice-engine interface pointer taken from the active VSM render
  descriptor, with virtual dispatch at byte offset `+0x78`.

When that virtual call returns status zero, the builder uses the sample
count returned through its output parameter and reads signed 16-bit samples
from the 0x200-byte temporary area. Each value is converted to float with
the observed expression `(float)(int)sample / 32767.0f` and appended
through `FUN_180062300`. The temporary 0x200-byte area and the copied
event/chunk record are then released before the next record is processed.

The decompilation also contains a counter guard: after a successful
voice-engine call, the local counter is incremented while it is below
`0xC4C`; sample conversion/appending only occurs after that condition is
false. The exact semantic role of this counter has not been named, so it
is recorded as a raw observed gate rather than labeled as a specific
latency, preroll or warm-up interval.

When the render option is not exactly `0xAC44`, this builder's inspected
control flow initializes the output triple to zero and cleans up the
intermediate event vector. No alternate sample-rate conversion branch is
shown in this function. The invalid descriptor, unavailable voice engine,
and failed request-preparation paths likewise return an empty result
triple.

This makes the first builder a specific VSM voice-engine block conversion
path, not a generic float-frame interface. It still does not establish
whether that VSM voice-engine virtual method enters the active AI Megpoid
S5API model graph.

## Alternate builder: `FUN_18008CC10`

The alternate builder also returns a three-qword vector descriptor and
the callback consumes its begin/end pointers as float elements. Its body
selects render-state/model objects through several virtual calls, prepares
per-request state, copies context data, and updates a collection of
per-render entries protected by mutexes.

Its output population depends on additional helpers including
`FUN_18006A050`, `FUN_180087140`, `FUN_1800889C0`,
`FUN_180086480` and `FUN_180086C60`. Their full data contracts and
the relationship of the resulting float vector to the active AI Megpoid
model output are not yet recovered. This branch should not be labeled as
the final PCM or S5API spectral output solely from its float-vector type.

## Consequence for the Android callback port

The Android bridge currently preserves the two callback planes separately,
which is safe for lossless capture. For this VSM invocation path, tests
should additionally include an aliasing case where both source pointers
refer to the same float array. The bridge must preserve that source behavior
without interpreting the planes as stereo channels.

The WAV writer's two-channel interleave remains an inspection/export format
only. Since this callback path supplies the same pointer twice, a resulting
two-channel WAV will contain duplicated channel data for these calls; it
must not be described as confirmed stereo rendering.

## Alternate builder: confirmed model/cache control-flow (partial)

The visible body of `FUN_18008CC10` already shows a more stateful path
than the direct 44.1 kHz voice-engine conversion:

1. It resolves the active voice/runtime object through an object vtable
   method at byte offset `+0xA0`). A null result returns an all-zero
   three-qword vector descriptor.
2. It selects a voice/category value from the VSM render context or the
   current MIDI track's property storage, then calls the resolved object's
   vtable method at `+0x48`). A fallback object method at `+0x28` is used
   when the first lookup fails.
3. It resolves a second object through vtable slot `+0x80`), using
   `FUN_180123D00(renderContext)` as the key/context argument. It then
   queries object metadata through slots `+0x20), `+0x18) and
   `+0x70`, and prepares several intermediate descriptors using
   `FUN_180087140`.
4. When the first descriptor is absent, `FUN_180086C60` prepares a
   fallback descriptor and the builder merges it with the first result.
   The selected descriptors are passed to `FUN_1800889C0`), which returns
   status values that control cache lookup/creation and cleanup.
5. The cache bookkeeping is not a simple linear buffer. It uses
   0x50-byte-stride entries, several mutex-protected reference counters
   and separate cache collections owned by the render context. The code
   increments/decrements those counters on the success and failure paths.
6. The builder constructs render parameters including the constants
   `32000` and `0xA0`, calls `FUN_1800A06C0`, and releases a temporary
   processing object through `FUN_180005C00`. If the returned state
   contains the success flag in stack local `local_128`, it calls
   `FUN_18006A050(param_1, local_140)`. This helper computes the source
   byte length as `end - begin`, divides by four to obtain a float-element
   count, allocates a new output vector buffer of that size and copies the
   source bytes verbatim with `memcpy`. It performs no sample conversion,
   scaling, normalization or interleaving. If the success flag is false,
   the returned vector triple is reset to zero.

The helper `FUN_18006A050` is not unique to the partial-render wrapper:
its direct callers also include `FUN_1800A06C0` (call at
`0x1800A1B99`). This confirms that the upstream processing stage uses the
same byte-preserving vector-copy routine for one of its intermediate/output
buffers. The helper itself remains packaging/ownership code rather than a
sample generator.

## Alternate sample-stream output stage: rate fields, block reads and clipping

The previously missing value-producing body of `FUN_1800A06C0` was
inspected directly in the supplied `VSM.dll` machine code. It constructs a
sample-stream processing object through `FUN_1800050E0` with these explicit
arguments at the callsite:

- first rate-like integer: `0x7D00` = 32,000;
- second rate-like integer: `0xAC44` = 44,100;
- a 16-bit mode/selector argument: `1`;
- a pointer to a local descriptor passed on the stack.

The semantic names and direction contract of those fields are not exposed
by this callsite alone. However, the same function calculates its requested
float output element count by taking a local integer length, converting it
to double, multiplying by 44,100.0 and dividing by 32,000.0, then truncating
to a signed integer. This is concrete evidence that the alternate path
scales sample count by the 32,000-to-44,100 rate ratio.

The function allocates a temporary block of `0x2000` bytes (2,048
float32 elements). It repeatedly asks `FUN_180005590` to fill that buffer
with up to `0x800` float elements at a time. The helper returns a boolean
status; its first branch dispatches through a nested source object's vtable
slot `+0x10` with the requested count and destination pointer, while
other branches handle already buffered data/state. The complete source
object and its sample production method are still being recovered.

For each successfully retrieved element, `FUN_1800A06C0` applies a
saturating clamp. The two comparison constants were read from the PE
`.rdata` bytes:

- `0x180364E70` = float32 `+1.0`;
- `0x180365140` = float32 `-1.0`.

Values below the lower bound are replaced with `-1.0`; values above the
upper bound are replaced with `+1.0`; values inside the range are retained.
Each resulting float is appended into a local vector using
`FUN_180062300`.

The called sample-stream reader `FUN_180005590` has the raw call
contract `(streamObject, destinationFloatPointer, requestedFloatCount)`
and returns a boolean success value in `AL`. If its internal read-ahead
buffer is empty, it calls the stream object's nested source interface at
object-relative `+0x58`, virtual slot `+0x10`, passing the requested count
and destination pointer by reference. Otherwise it drains/copies data from
its existing ring/buffer state and updates its read cursor. The helper also
uses an internal buffered-copy routine (`FUN_1802C023A`) and an internal
ring/read helper (`FUN_1800058A0`). This confirms that
`FUN_180005590` is the block reader for a stateful float sample stream;
the concrete producer behind its nested `+0x58/+0x10` interface remains
unresolved.

The processing object constructor `FUN_1800050E0` stores the callsite's
rate-like values at object offsets `+0x08` and `+0x0C`, and stores the
16-bit selector `1` at `+0x10`. It also initializes stream and ring
state. The callsite passes `32000` then `44100`; the exact meaning and
direction of these fields still need confirmation from the producer
interface, but their relationship agrees with the observed output-count
ratio above.

When the requested element count is exhausted, the local vector is copied
into the caller's result object through `FUN_18006A050`, and the success
byte at result-object offset `+0x20` is set to `1`. The outer
`FUN_18008CC10` then sees that success state and makes a second deep copy
of the returned vector into its own callback-result vector. Thus the
alternate path contains two distinct vector ownership/copy stages after
the sample-stream processing.

This closes more of the alternate branch's value path:

```text
FUN_18008CC10
  -> FUN_1800A06C0
       FUN_1800050E0(rate fields 32000, 44100, mode 1)
       -> FUN_180005590(temp float block, <= 2048 elements)
       -> clamp samples to [-1.0, +1.0]
       -> append with FUN_180062300
       -> deep-copy local vector with FUN_18006A050
       -> set result success byte +0x20
  -> FUN_18006A050 (second vector deep copy)
  -> VSM partial-render callback std::function
```

The evidence supports a rate-scaled, sample-domain float output sequence
rather than a 513-bin complex spectrum at this boundary. It does not yet
establish whether the underlying source object is the active Megpoid
S5API model's output, the producer-side sample layout, the exact
resampling/filter algorithm, the stream's timeline origin, or the
eventual channel/sample format after VAE consumes the duplicated callback
planes. Do not equate this boundary with verified final PCM.

These observations establish that the alternate branch is driven by
voice/runtime-object resolution, per-render model/cache state and prepared
input descriptors. `FUN_18006A050` is only a vector deep-copy helper; the
value-producing stage is upstream in `FUN_1800A06C0`. The exact neural
graph, semantics of the opaque intermediate descriptors and sample units
of the resulting floats are not yet recovered. A float-vector return type
does not make this branch a proven active Megpoid S5API spectrum or final
PCM path.

## Remaining work

1. Trace the nested source interface reached by `FUN_180005590` through
   stream-object `+0x58` / vtable slot `+0x10`, including the producer
   object, sample layout and timeline origin.
2. Confirm the role/order of the `32000` and `44100` fields initialized
   by `FUN_1800050E0`, and inspect `FUN_1800058A0` ring/read handling.
3. Identify which VSM voice/runtime object and model graph feed this
   sample-stream processing object.
4. Find the VAE guide-sound record consumer and determine how the two
   duplicated owned buffers are used or transformed.
5. Connect the alternate sample-stream input object to the active S5API
   per-sequence/model processing only after owner and pointer dataflow are
   demonstrated.
6. Recover the host callsite that passes the VAE callback object into
   VSM's seventh partial-render argument.
