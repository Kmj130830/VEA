// Focused static trace for the S5API frame-indexed pitch/F0 source path.
// No target code is executed.
import ghidra.app.decompiler.DecompInterface;
import ghidra.app.decompiler.DecompileOptions;
import ghidra.app.decompiler.DecompileResults;
import ghidra.app.script.GhidraScript;
import ghidra.program.model.address.Address;
import ghidra.program.model.listing.Function;
import ghidra.program.model.listing.Instruction;
import ghidra.program.model.listing.InstructionIterator;
import ghidra.program.model.symbol.Reference;
import ghidra.program.model.symbol.ReferenceIterator;
import java.io.File;
import java.io.PrintWriter;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.Map;

public class ExportS5PitchTrackTrace extends GhidraScript {
    private static final String[] TARGETS = {
        "1800782e0", // expands a timed record field into a frame-indexed float track
        "180078590", // expands a per-record resolved value into a frame-indexed integer track
        "180025850", // per-record value resolver used by FUN_180078590
        "180021c50", // phone-label category/value resolver used by the mask predicate
        "180025350", // event-label property resolver used during render-record preparation
        "180010ed0", // vector constructor used for 0x58-byte event rows
        "180007330", // first transformation of the source event vector
        "180007cb0", // second transformation before frame-record preparation
        "180007740", // break/silence event normalization
        "180007a90", // rest-marker removal and event endpoint rewrite
        "180007ec0", // minimum-duration event filtering
        "18006a860", // prepares the timed record buffer consumed by both track builders
        "180085d10", // orchestration caller for the two frame-indexed tracks
        "18006a470", // scalar helper called during the later frame/pitch loop
        "180074a50", // per-event descriptor/category query used by the frame loop
        "18003ab70", // phone-event/frame loop that builds frame-state inputs
        "18006c720", // phone-event feature matrix builder
        "18003e920", // two pre-projections and Gaussian pitch-tail caller
        "180076080", // stateful frame preparation
        "180077520", // post-frame vector projection
        "18003be50", // fast-exp helper used by pitch-distribution construction
        "1800ced10", // loads render-root phase-track activation flags from the selected VTB2 options
        "1800e1b30", // VTB2 option getter for render-root +0x1F70
        "1800e1eb0", // VTB2 option getter for render-root +0x1F71
        "1800e1430", // VTB2 option getter for render-root +0x1F72
        "1800e15f0", // VTB2 option getter for render-root +0x1F73
        "1800d5a00", // allocates and configures the render-root per-state phase-transform object
        "1801292f0", // wrapper that allocates and constructs one phase/interpolation/FFT state
        "180128ee0", // initializes the concrete 0xb8-byte phase-transform state
        "180129910", // destroys the concrete phase-transform state internals
        "18012a9a0", // builds the phase-transform frame window stored at state +0x20
        "18004e580", // constructs the embedded FFT executor/plan at state +0x38
        "18002ace0", // destroys the embedded FFT executor/plan
        "180129a80", // pointer-wrapper destructor for a per-state transform object
        "180129190", // constructs the separate carrier-spectrum state
        "180129450", // destroys the separate carrier-spectrum state
        "18012b310", // per-state phase transform dispatcher
        "18012b620", // scalar per-state phase-history/FFT transform
        "18012b330", // multi-state phase transform dispatcher
        "18012bb30", // batched per-state phase transform
        "180040630", // configured transform/FFT executor called by the phase transform
        "180082a30", // low-level transform primitive selected by the executor
        "18012b140", // caller/wrapper for the neighboring phase-transform helper
        "18012b150", // per-frame phase-transform helper on an adjacent state layout
        "18012b320", // caller/wrapper for the neighboring phase-transform helper
        "18012b4a0", // per-frame phase-history/transform helper on an adjacent state layout
        "18012b450", // phase-state update helper called by the render loop
        "18012b470", // phase-state update helper called by the render loop
        "18000fa00", // bounded frame-buffer initialization helper used by C740
        "1800925f0", // API wrapper that calls FUN_180126C20
        "1800ae770", // render-context wrapper using FUN_1800C4730
        "1800ae8e0", // render-context wrapper using FUN_1800C4730
        "1800ae950", // render-context wrapper using FUN_1800C4730
        "180127330", // render-model/state preparation immediately before render entry
        "1801271a0", // render-state query performed after the render call
        "18012b490", // renderer state query used by the context wrapper
        "180010110", // sizes and resizes the executor's per-size FFT plan table
        "18000ca10", // capacity-growth helper used by the FFT plan table initializer
        "18004ec80", // initializes one per-size FFT plan descriptor and its buffers
        "180082220", // fills the integer plan schedule and companion FFT table
        "18007a000", // maps FFT size to an executor plan-table index
        "18007d700", // negative-direction complex FFT kernel used by the real FFT wrapper
        "18007fca0", // positive-direction complex FFT kernel used by the real FFT wrapper
        "18007e140", // fixed-size permutation/initial stage helper called by both direction kernels
        "18007e820", // fixed 32-point transform kernel used by the staged core
        "18007ddc0", // alternate fixed-size butterfly used in staged core paths
        "18007db00", // shared permutation preparation called by both direction kernels
        "18007cb90", // negative-direction large-FFT preparation
        "18007f170", // positive-direction large-FFT preparation
        "18007fff0", // small large-FFT core selected below size 0x81
        "1800800c0", // middle large-FFT core selected below size 0x201
        "1800803f0", // radix-stage combine routine used inside the medium/large core
        "180080940", // alternate radix-stage combine routine used inside the medium/large core
        "180081080", // large FFT core selected at and above size 0x201
        "18007c1c0", // negative-direction post-kernel real-spectrum stage
        "18007b930", // positive-direction post-kernel real-spectrum stage
        "180126c20", // outer caller of the render entry wrapper
        "18012c730", // per-frame phase-state flag setter called before processing
        "18012c740", // inverse transform, normalization, overlap-add and output window
        "1800c4730", // render context/state accessor used by the outer wrapper
        "1800aec40", // outer caller of the raw phase producer
        "1800c7ad0"  // raw phase producer and phase-transform state caller
    };

    @Override
    public void run() throws Exception {
        String[] args = getScriptArgs();
        if (args.length < 1) throw new IllegalArgumentException(
            "Usage: ExportS5PitchTrackTrace.java <output.md>");
        File output = new File(args[0]);
        if (output.getParentFile() != null) output.getParentFile().mkdirs();

        LinkedHashMap<Address, Function> functions = new LinkedHashMap<>();
        for (String hex : TARGETS) {
            monitor.checkCancelled();
            Function function = findFunction(hex);
            if (function != null) functions.put(function.getEntryPoint(), function);
        }

        try (PrintWriter out = new PrintWriter(Files.newBufferedWriter(
                output.toPath(), StandardCharsets.UTF_8))) {
            out.println("# S5API frame-indexed pitch/F0 source trace");
            out.println();
            out.println("> Static Ghidra decompilation only. S5API.dll is not executed.");
            out.println();
            out.println("- Program: " + currentProgram.getName());
            out.println("- Architecture: " + currentProgram.getLanguage().getLanguageID().getIdAsString());
            out.println("- Image base: " + currentProgram.getImageBase());
            out.println();

            out.println("## Target function resolution");
            out.println();
            out.println("| Requested address | Function entry | Function name | Body bytes |");
            out.println("|---:|---:|---|---:|");
            for (String hex : TARGETS) {
                Address requested = toAddr(hex);
                Function function = findFunction(hex);
                if (function == null) {
                    out.printf("| %s | - | not recovered | - |%n", requested);
                } else {
                    out.printf("| %s | %s | %s | %d |%n",
                        requested, function.getEntryPoint(), function.getName(),
                        function.getBody().getNumAddresses());
                }
            }
            out.println();

            out.println("## String constants used by the frame gate predicate");
            out.println();
            out.println("| Address | Bytes as C string |");
            out.println("|---:|---|");
            for (String address : new String[] {
                    "18019b794", "18019b798", "18019b79c", "18019b7a0",
                    "18019bac0" }) {
                out.printf("| %s | `%s` |%n",
                    address, readCString(address, 48));
            }
            out.println();

            out.println("## Direct call references to target functions");
            out.println();
            out.println("| Target entry | Caller | Callsite |");
            out.println("|---:|---|---:|");
            LinkedHashMap<Address, ArrayList<Address>> callsites =
                new LinkedHashMap<>();
            for (String hex : TARGETS) {
                Function target = findFunction(hex);
                if (target == null) continue;
                ReferenceIterator refs = currentProgram.getReferenceManager()
                    .getReferencesTo(target.getEntryPoint());
                while (refs.hasNext()) {
                    monitor.checkCancelled();
                    Reference reference = refs.next();
                    if (!reference.getReferenceType().isCall()) continue;
                    Function caller = currentProgram.getFunctionManager()
                        .getFunctionContaining(reference.getFromAddress());
                    if (caller == null) continue;
                    callsites.computeIfAbsent(caller.getEntryPoint(),
                        ignored -> new ArrayList<>()).add(reference.getFromAddress());
                    out.printf("| %s | %s at %s | %s |%n",
                        target.getEntryPoint(), caller.getName(),
                        caller.getEntryPoint(), reference.getFromAddress());
                }
            }
            if (callsites.isEmpty()) out.println("| - | no direct call references recovered | - |");
            out.println();

            out.println("## Target decompilations");
            out.println();
            DecompInterface decompiler = new DecompInterface();
            decompiler.setOptions(new DecompileOptions());
            decompiler.openProgram(currentProgram);
            try {
                for (String hex : TARGETS) {
                    monitor.checkCancelled();
                    Function function = findFunction(hex);
                    out.println("### Requested " + hex + " (" +
                        (function == null ? "not recovered" :
                        function.getName() + " at " + function.getEntryPoint()) + ")");
                    out.println();
                    if (function == null) {
                        out.println("- No function contains this address.");
                        out.println();
                        continue;
                    }
                    DecompileResults result = decompiler.decompileFunction(
                        function, 60, monitor);
                    if (result != null && result.decompileCompleted() &&
                        result.getDecompiledFunction() != null) {
                        out.println("```c");
                        out.println(result.getDecompiledFunction().getC());
                        out.println("```");
                    } else {
                        out.println("- Decompilation unavailable: " +
                            (result == null ? "no result" : result.getErrorMessage()));
                    }
                    out.println();
                }
            } finally {
                decompiler.dispose();
            }

            out.println("## Direct callers of the render orchestration function");
            out.println();
            Function orchestration = findFunction("180085d10");
            if (orchestration == null) {
                out.println("- Render orchestration function was not recovered.");
            } else {
                out.println("- Entry: " + orchestration.getEntryPoint());
                out.println("- Primary symbol: " +
                    currentProgram.getSymbolTable().getPrimarySymbol(
                        orchestration.getEntryPoint()));
                out.println();
                out.println("| Reference type | From address | Containing function |");
                out.println("|---|---:|---|");
                ReferenceIterator callerRefs = currentProgram.getReferenceManager()
                    .getReferencesTo(orchestration.getEntryPoint());
                boolean foundReference = false;
                boolean foundDirectCaller = false;
                while (callerRefs.hasNext()) {
                    monitor.checkCancelled();
                    Reference reference = callerRefs.next();
                    foundReference = true;
                    Function caller = currentProgram.getFunctionManager()
                        .getFunctionContaining(reference.getFromAddress());
                    out.printf("| %s | %s | %s |%n",
                        reference.getReferenceType().getName(),
                        reference.getFromAddress(),
                        caller == null ? "no containing function" :
                            caller.getName() + " at " + caller.getEntryPoint());
                    if (!reference.getReferenceType().isCall() || caller == null) continue;
                    foundDirectCaller = true;
                    out.println();
                    out.println("### " + caller.getName() + " at " +
                        caller.getEntryPoint() + ", call " + reference.getFromAddress());
                    out.println();
                    DecompileResults callerResult = decompiler.decompileFunction(
                        caller, 60, monitor);
                    if (callerResult != null && callerResult.decompileCompleted() &&
                        callerResult.getDecompiledFunction() != null) {
                        out.println("```c");
                        out.println(callerResult.getDecompiledFunction().getC());
                        out.println("```");
                    } else {
                        out.println("- Caller decompilation unavailable: " +
                            (callerResult == null ? "no result" : callerResult.getErrorMessage()));
                    }
                    out.println();
                    out.println("Call-site instruction context:");
                    out.println();
                    ArrayList<Instruction> callerInstructions = instructionsOf(caller);
                    int callerIndex = instructionIndex(callerInstructions,
                        reference.getFromAddress());
                    printWindow(out, callerInstructions, callerIndex, 48, 16);
                    out.println();
                }
                if (!foundReference) out.println("| - | - | no references recovered |");
                if (foundReference && !foundDirectCaller) {
                    out.println();
                    out.println("- No direct call references recovered; inspect data references and callback registration.");
                }
            }
            out.println();

            out.println("## Direct-call instruction windows");
            out.println();
            out.println("Windows include 32 instructions before each call and 8 after it.");
            out.println();
            for (Map.Entry<Address, ArrayList<Address>> item : callsites.entrySet()) {
                Function caller = currentProgram.getFunctionManager()
                    .getFunctionAt(item.getKey());
                if (caller == null) continue;
                ArrayList<Instruction> instructions = instructionsOf(caller);
                for (Address callAddress : item.getValue()) {
                    monitor.checkCancelled();
                    int index = instructionIndex(instructions, callAddress);
                    out.println("### " + caller.getName() + " at " +
                        caller.getEntryPoint() + ", call " + callAddress);
                    out.println();
                    printWindow(out, instructions, index, 32, 8);
                    out.println();
                }
            }

            out.println("## Render-worker phase argument register origins");
            out.println();
            Function renderWorker = findFunction("1800c7ad0");
            if (renderWorker == null) {
                out.println("- FUN_1800c7ad0 was not recovered.");
            } else {
                ArrayList<Instruction> workerInstructions = instructionsOf(renderWorker);
                out.println("### Render-worker entry block");
                out.println();
                out.println("The first 180 instructions expose the ABI register-save and argument-transfer prologue.");
                out.println();
                printWindow(out, workerInstructions, 0, 0, 179);
                out.println();
                out.println("### All XMM10 and R15D references in FUN_1800c7ad0");
                out.println();
                out.println("| Address | Instruction |");
                out.println("|---:|---|");
                int registerReferences = 0;
                for (Instruction instruction : workerInstructions) {
                    monitor.checkCancelled();
                    String text = instruction.toString().toUpperCase();
                    if (text.contains("XMM10") || text.contains("R15D")) {
                        out.printf("| %s | `%s` |%n",
                            instruction.getAddress(), instruction.toString());
                        registerReferences++;
                    }
                }
                if (registerReferences == 0) {
                    out.println("| - | no XMM10/R15D references recovered |");
                }
                out.println();
            }

            out.println("## Extended per-state phase-transform argument provenance");
            out.println();
            out.println("The windows below include 160 instructions before and 24 after each direct call.");
            out.println("They are intended to expose the caller's last reaching assignments to XMM10/R15D");
            out.println("and the state/output/input pointer setup. Instruction proximity is not, by itself,");
            out.println("a complete register dataflow proof across branches or calls.");
            out.println();
            for (String targetHex : new String[] { "18012b310", "18012b330" }) {
                monitor.checkCancelled();
                Function target = findFunction(targetHex);
                out.println("### Target " + targetHex + " (" +
                    (target == null ? "not recovered" : target.getName() + " at " +
                        target.getEntryPoint()) + ")");
                out.println();
                if (target == null) {
                    out.println("- Target function was not recovered.");
                    out.println();
                    continue;
                }
                ReferenceIterator refs = currentProgram.getReferenceManager()
                    .getReferencesTo(target.getEntryPoint());
                boolean found = false;
                while (refs.hasNext()) {
                    monitor.checkCancelled();
                    Reference reference = refs.next();
                    if (!reference.getReferenceType().isCall()) continue;
                    Function caller = currentProgram.getFunctionManager()
                        .getFunctionContaining(reference.getFromAddress());
                    if (caller == null) continue;
                    found = true;
                    out.println("#### " + caller.getName() + " at " +
                        caller.getEntryPoint() + ", call " + reference.getFromAddress());
                    out.println();
                    ArrayList<Instruction> callerInstructions = instructionsOf(caller);
                    int callIndex = instructionIndex(
                        callerInstructions, reference.getFromAddress());
                    printWindow(out, callerInstructions, callIndex, 160, 24);
                    out.println();
                }
                if (!found) out.println("- No direct call reference recovered.");
                out.println();
            }

            out.println("## Render-root pitch, phase and selector field producers and consumers");
            out.println();
            out.println("The following offsets are byte offsets from the render-root pointer.");
            out.println("Their semantics are only as specific as the call/dataflow evidence listed here:");
            out.println("- +0x07E0: ordinary accumulated raw phase track; its midpoint sample enters the delayed theta/F0 ring.");
            out.println("- +0x0180: history delay in frames for the delayed theta/F0 selection.");
            out.println("- +0x0CD2/+0x0CD3/+0x0CD4/+0x0CD6: delayed theta/F0 ring slot count, pair width, write cursor and data pointer.");
            out.println("- +0x0DB2 and +0x1F71: independent selector flags for delayed theta/F0 alignment.");
            out.println("- +0x1F80: separate raw phase-track pointer passed as B620 input.");
            out.println("- +0x3328: scalar per-state phase-transform object pointer.");
            out.println("- +0x3330: scalar per-state one-sided complex-spectrum destination passed to B620.");
            out.println("- +0x3420/+0x3428: begin/end pointers for the transform-state pointer array.");
            out.println("- +0x3438: base pointer for corresponding 0x18-byte output descriptors.");
            out.println("- +0x3412/+0x36c8: selector/state branch controls around phase processing; exact semantic split remains under analysis.");
            out.println("- +0x3570: double source read while calculating the scalar stored at +0x36A8; meaning is not yet assigned.");
            out.println("- +0x3678: frame-validity fallback scalar.");
            out.println("- +0x3684/+0x3690: frame-control index stride and value-array pointer used before the +0x36A8 store.");
            out.println("- +0x36A8: interpolated per-frame control used by a later multi-state branch; it is distinct from the ring-selected theta_ctr.");
            out.println();
            long[] trackedRootOffsets = {
                0x07e0L, 0x0180L, 0x0cd2L, 0x0cd3L, 0x0cd4L, 0x0cd6L,
                0x0db2L, 0x1f70L, 0x1f71L, 0x1f72L, 0x1f73L, 0x1f80L,
                0x3328L, 0x3330L, 0x3412L,
                0x3420L, 0x3428L, 0x3438L, 0x3570L, 0x3678L, 0x3684L,
                0x3690L, 0x36a8L, 0x36c8L
            };
            LinkedHashMap<Address, Function> fieldFunctions = new LinkedHashMap<>();
            out.println("| Function | Entry | Address | Instruction | Matched root offset(s) |");
            out.println("|---|---:|---:|---|---|");
            InstructionIterator fieldIterator = currentProgram.getListing().getInstructions(
                currentProgram.getMemory().getAllInitializedAddressSet(), true);
            while (fieldIterator.hasNext()) {
                monitor.checkCancelled();
                Instruction instruction = fieldIterator.next();
                Function containing = currentProgram.getFunctionManager()
                    .getFunctionContaining(instruction.getAddress());
                if (containing == null) continue;
                ArrayList<String> matchedOffsets = new ArrayList<>();
                for (int operand = 0; operand < instruction.getNumOperands(); operand++) {
                    for (Object object : instruction.getOpObjects(operand)) {
                        if (!(object instanceof ghidra.program.model.scalar.Scalar)) continue;
                        long value = ((ghidra.program.model.scalar.Scalar)object).getUnsignedValue();
                        for (long targetOffset : trackedRootOffsets) {
                            if (value == targetOffset) {
                                String label = "0x" + Long.toHexString(targetOffset);
                                if (!matchedOffsets.contains(label)) matchedOffsets.add(label);
                            }
                        }
                    }
                }
                if (matchedOffsets.isEmpty()) continue;
                fieldFunctions.put(containing.getEntryPoint(), containing);
                out.printf("| `%s` | `%s` | `%s` | `%s` | %s |%n",
                    containing.getName(), containing.getEntryPoint(), instruction.getAddress(),
                    escape(instruction.toString()), String.join(", ", matchedOffsets));
            }
            out.println();
            out.println("## Focused render-worker windows around the B620 output pointer");
            out.println();
            Function focusedRenderWorker = findFunction("1800c7ad0");
            if (focusedRenderWorker == null) {
                out.println("- FUN_1800c7ad0 was not recovered.");
            } else {
                ArrayList<Instruction> renderInstructions = instructionsOf(focusedRenderWorker);
                String[] focusAddresses = {
                    "1800c8278", "1800c8d48", "1800c9043", "1800c9414",
                    "1800c9729", "1800ca582"
                };
                for (String focusAddress : focusAddresses) {
                    out.println("### Render-worker instruction window at " + focusAddress);
                    out.println();
                    int focusIndex = instructionIndex(renderInstructions, toAddr(focusAddress));
                    printWindow(out, renderInstructions, focusIndex, 40, 48);
                    out.println();
                }
            }

            // The four VTB2 getters are reached by FUN_1800ced10 and populate
            // render-root +0x1F70..+0x1F73. Include them explicitly: their
            // property-hash literals are not visible as direct root-offset users.
            String[] phaseGateGetterAddresses = {
                "1800e1b30", "1800e1eb0", "1800e1430", "1800e15f0"
            };
            for (String getterAddress : phaseGateGetterAddresses) {
                Function getter = findFunction(getterAddress);
                if (getter != null) fieldFunctions.put(getter.getEntryPoint(), getter);
            }

            out.println();
            out.println("## Decompilation of functions touching tracked render-root fields and phase-gate getters");
            out.println();
            DecompInterface fieldDecompiler = new DecompInterface();
            fieldDecompiler.setOptions(new DecompileOptions());
            fieldDecompiler.openProgram(currentProgram);
            try {
                for (Function function : fieldFunctions.values()) {
                    monitor.checkCancelled();
                    out.println("### " + function.getName() + " at " + function.getEntryPoint());
                    out.println();
                    DecompileResults result = fieldDecompiler.decompileFunction(
                        function, 60, monitor);
                    if (result != null && result.decompileCompleted() &&
                        result.getDecompiledFunction() != null) {
                        out.println("```c");
                        out.println(result.getDecompiledFunction().getC());
                        out.println("```");
                    } else {
                        out.println("- Decompilation unavailable: " +
                            (result == null ? "no result" : result.getErrorMessage()));
                    }
                    out.println();
                }
            } finally {
                fieldDecompiler.dispose();
            }

            out.println("## All calls inside the phone/frame loop");
            out.println();
            Function loop = findFunction("18003ab70");
            if (loop == null) {
                out.println("- FUN_18003ab70 was not recovered.");
            } else {
                ArrayList<Instruction> instructions = instructionsOf(loop);
                int callNumber = 0;
                for (int i = 0; i < instructions.size(); i++) {
                    monitor.checkCancelled();
                    Instruction instruction = instructions.get(i);
                    if (!"CALL".equalsIgnoreCase(instruction.getMnemonicString())) continue;
                    callNumber++;
                    out.println("### Call " + callNumber + " at " + instruction.getAddress());
                    out.println();
                    printWindow(out, instructions, i, 24, 5);
                    out.println();
                }
                if (callNumber == 0) out.println("- No call instructions recovered.");
            }
        }
        println("S5API pitch-track trace written: " + output.getAbsolutePath());
    }

    private String escape(String value) {
        return value.replace("|", "\\|").replace("\n", " ");
    }

    private String readCString(String hex, int maximumBytes) throws Exception {
        StringBuilder result = new StringBuilder();
        Address start = toAddr(hex);
        for (int index = 0; index < maximumBytes; index++) {
            monitor.checkCancelled();
            int value;
            try {
                value = getByte(start.add(index)) & 0xff;
            } catch (Exception exception) {
                result.append("<unreadable>");
                break;
            }
            if (value == 0) break;
            if (value >= 0x20 && value <= 0x7e && value != '\\' && value != '`') {
                result.append((char)value);
            } else {
                result.append(String.format("\\\\x%02x", value));
            }
        }
        return result.toString();
    }

    private Function findFunction(String hex) {
        Address address = toAddr(hex);
        Function function = currentProgram.getFunctionManager().getFunctionAt(address);
        if (function == null) {
            function = currentProgram.getFunctionManager().getFunctionContaining(address);
        }
        return function;
    }

    private ArrayList<Instruction> instructionsOf(Function function) {
        ArrayList<Instruction> result = new ArrayList<>();
        InstructionIterator iterator = currentProgram.getListing()
            .getInstructions(function.getBody(), true);
        while (iterator.hasNext()) result.add(iterator.next());
        return result;
    }

    private int instructionIndex(ArrayList<Instruction> instructions, Address address) {
        for (int i = 0; i < instructions.size(); i++) {
            if (instructions.get(i).getAddress().equals(address)) return i;
        }
        return -1;
    }

    private void printWindow(
        PrintWriter out, ArrayList<Instruction> instructions,
        int center, int before, int after) {
        if (center < 0) {
            out.println("- Call instruction was not found in the caller body.");
            return;
        }
        out.println("| Address | Instruction |");
        out.println("|---:|---|");
        int begin = Math.max(0, center - before);
        int end = Math.min(instructions.size(), center + after + 1);
        for (int i = begin; i < end; i++) {
            Instruction instruction = instructions.get(i);
            out.printf("| %s | `%s` |%n",
                instruction.getAddress(), instruction.toString());
        }
    }
}
