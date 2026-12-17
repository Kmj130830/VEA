import ghidra.app.decompiler.DecompInterface;
import ghidra.app.decompiler.DecompileOptions;
import ghidra.app.decompiler.DecompileResults;
import ghidra.app.script.GhidraScript;
import ghidra.program.model.address.Address;
import ghidra.program.model.listing.Function;
import ghidra.program.model.listing.Instruction;
import ghidra.program.model.listing.InstructionIterator;
import ghidra.program.model.symbol.Reference;
import java.io.File;
import java.io.PrintWriter;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

/**
 * Static trace for the S5API model-context converter callback at byte offset +0x208.
 *
 * The script:
 *  - resolves the known typed-array conversion functions and their direct callers;
 *  - scans decoded x64 instructions for accesses to displacement 0x208;
 *  - records indirect CALL instructions and nearby Win64 argument setup;
 *  - decompiles only the bounded set of functions surrounding those accesses.
 *
 * It does not execute S5API.dll or invoke any callback.
 */
public class ExportS5F16CallbackTrace extends GhidraScript {
    private static final int MAX_OFFSET_HITS = 400;
    private static final int WINDOW_BEFORE = 18;
    private static final int WINDOW_AFTER = 8;
    private static final int MAX_DECOMPILED_FUNCTIONS = 84;

    /*
     * Parent-relative projections of the callback slot. These are arithmetic
     * candidates only: the actual memory base must be validated at each site.
     */
    private static final String[][] PARENT_CONTEXT_OFFSETS = {
        {"4c8", "Func_47a12a73 -> FUN_180056d60 child context at +0x38, then +0x208"},
        {"878", "Func_47a12a73 -> FUN_180056d60 child context at +0x3e8, then +0x208"},
        {"aa0", "Func_47a12a73 direct parser context at +0x898, then +0x208"},
        {"ef0", "Func_47a12a73 direct parser context at +0xce8, then +0x208"},
        {"cc8", "Func_47a12a73 alternate parser context at +0xac0, then +0x208"},
        {"388", "Func_4e22ccf5 parser context at +0x180, then +0x208"},
        {"cc0", "Func_5fd62874 parser context at +0xab8, then +0x208"}
    };

    private static final String[] TARGETS = {
        "1800656e0", // typed *F32/*F16 tensor conversion
        "18005e120", // second typed-array conversion path using the same +0x208 slot
        "180060270", // caller which passes its model context as converter receiver
        "18001e360", // caller which passes its context's first pointer as converter receiver
        "180056d60", // constructs the parent model state and supplies two parser subcontexts
        "180012530", // allocates/initializes the top-level model-state object
        "180012240", // initializes the embedded model state at parent +0x288
        "180012b40", // initializes a related aligned-buffer/context object
        "1800697f0", // pitch-range/model defaults before parser contexts are used
        "180056f40", // optional model property/weight helper; its +0x208 is a buffer pointer, not F16
        "180183dc4", // allocator used by the top-level model state and nested objects
        "180057880", // alternate caller of the typed-array setup path
        "1800873a0", // exported model parser that also reaches the context setup
        "18008d650", // adjacent typed-JSON/model-context constructor
        "18008e350", // additional exported model parser entry
        "1800537e0", // writes and subsequently reads a +0x208 object field
        "18005c340", // nearby frame-model consumer; compare its +0x208 field use
        "1800114b0", // candidate +0x208 field writer
        "180012030", // candidate +0x208 field writer
        "180012530", // candidate +0x208 field writer
        "180013c00", // candidate +0x208 field writer
        "180015d10", // candidate +0x208 field writer/reader
        "1800bca40", // candidate +0x208 field writer
        "18017a760", // candidate +0x208 field writer
        "180006c80", // generic typed-node to float conversion
        "18000f5f0", // Base64 payload decoder
        "18000f6d0", // Base64 block decoder
        "18000b100", // ordered model-object lookup
        "18001b1f0", // salted parameter-key lookup path
        "180010260"  // digest implementation used by lookup-key construction
    };

    @Override
    public void run() throws Exception {
        String[] args = getScriptArgs();
        if (args.length < 1) {
            throw new IllegalArgumentException(
                "Usage: ExportS5F16CallbackTrace.java <output.md>");
        }
        File output = new File(args[0]);
        if (output.getParentFile() != null) output.getParentFile().mkdirs();

        LinkedHashMap<Address, Function> selected = new LinkedHashMap<>();
        ArrayList<Instruction> instructions = new ArrayList<>();
        ArrayList<Integer> offsetHitIndices = new ArrayList<>();

        for (String hex : TARGETS) {
            monitor.checkCancelled();
            Address address = toAddr(hex);
            Function function = currentProgram.getFunctionManager().getFunctionAt(address);
            if (function == null) {
                function = currentProgram.getFunctionManager().getFunctionContaining(address);
            }
            if (function == null) continue;
            selected.put(function.getEntryPoint(), function);
            for (Reference reference :
                    currentProgram.getReferenceManager().getReferencesTo(function.getEntryPoint())) {
                Function caller = currentProgram.getFunctionManager()
                    .getFunctionContaining(reference.getFromAddress());
                if (caller != null) selected.put(caller.getEntryPoint(), caller);
            }
        }

        InstructionIterator iterator = currentProgram.getListing().getInstructions(true);
        while (iterator.hasNext()) {
            monitor.checkCancelled();
            Instruction instruction = iterator.next();
            instructions.add(instruction);
            if (containsCallbackOffset(instruction)) {
                offsetHitIndices.add(instructions.size() - 1);
                Function owner = currentProgram.getFunctionManager()
                    .getFunctionContaining(instruction.getAddress());
                if (owner != null) selected.put(owner.getEntryPoint(), owner);
            }
        }

        try (PrintWriter out = new PrintWriter(
                Files.newBufferedWriter(output.toPath(), StandardCharsets.UTF_8))) {
            out.println("# S5API +0x208 model-context F16 converter callback trace");
            out.println();
            out.println("> Ghidra offline static analysis only. S5API.dll is not executed.");
            out.println();
            out.println("- Program: " + currentProgram.getName());
            out.println("- Architecture: " +
                currentProgram.getLanguage().getLanguageID().getIdAsString());
            out.println("- Image base: " + currentProgram.getImageBase());
            out.println("- Typed conversion target: RVA 0x656e0");
            out.println("- Callback context displacement: 0x208 bytes");
            out.println();

            out.println("## Direct references to typed conversion helpers");
            out.println();
            for (String hex : TARGETS) {
                Address address = toAddr(hex);
                Function target = currentProgram.getFunctionManager().getFunctionAt(address);
                if (target == null) {
                    target = currentProgram.getFunctionManager().getFunctionContaining(address);
                }
                out.println("### 0x" + hex + (target == null ? " (not recovered)" :
                    " — " + target.getName() + " at " + target.getEntryPoint()));
                if (target == null) {
                    out.println();
                    continue;
                }
                int count = 0;
                for (Reference reference :
                        currentProgram.getReferenceManager().getReferencesTo(target.getEntryPoint())) {
                    Function caller = currentProgram.getFunctionManager()
                        .getFunctionContaining(reference.getFromAddress());
                    out.println("- " + reference.getFromAddress() + " [" +
                        reference.getReferenceType() + "] from " +
                        (caller == null ? "<unknown>" : caller.getName()));
                    count++;
                }
                if (count == 0) out.println("- No direct references recovered.");
                out.println();
            }

            out.println("## All decoded instruction references to displacement +0x208");
            out.println();
            out.println("- Total matching instructions: " + offsetHitIndices.size());
            out.println("- Output cap: " + MAX_OFFSET_HITS);
            out.println();

            int emitted = 0;
            for (int hitIndex : offsetHitIndices) {
                monitor.checkCancelled();
                if (emitted >= MAX_OFFSET_HITS) break;
                Instruction hit = instructions.get(hitIndex);
                Function owner = currentProgram.getFunctionManager()
                    .getFunctionContaining(hit.getAddress());
                boolean isCall = hit.getMnemonicString().toUpperCase(Locale.ROOT).startsWith("CALL");

                out.println("### " + hit.getAddress() + (isCall ? " — INDIRECT/DIRECT CALL CANDIDATE" :
                    " — FIELD ACCESS"));
                out.println("- Function: " +
                    (owner == null ? "<unknown>" : owner.getName() + " at " + owner.getEntryPoint()));
                out.println("- Instruction: " + hit);
                out.println();
                out.println("~~~asm");
                int start = Math.max(0, hitIndex - WINDOW_BEFORE);
                int end = Math.min(instructions.size() - 1, hitIndex + WINDOW_AFTER);
                for (int i = start; i <= end; i++) {
                    Instruction nearby = instructions.get(i);
                    Function nearbyOwner = currentProgram.getFunctionManager()
                        .getFunctionContaining(nearby.getAddress());
                    if (owner != null && nearbyOwner != null &&
                        !owner.getEntryPoint().equals(nearbyOwner.getEntryPoint())) continue;
                    out.println(nearby.getAddress() + "  " + nearby);
                }
                out.println("~~~");
                out.println();
                emitted++;
            }
            if (offsetHitIndices.isEmpty()) {
                out.println("No decoded instruction operand explicitly rendered with displacement 0x208/208h.");
                out.println();
            } else if (offsetHitIndices.size() > MAX_OFFSET_HITS) {
                out.println("Output truncated after " + MAX_OFFSET_HITS + " matching instructions.");
                out.println();
            }

            out.println("## Parent-relative projections of parser-context +0x208 slots");
            out.println();
            out.println("> These offsets are derived by adding +0x208 to parser-context bases observed in callers. They are search candidates, not proof that every projected field is the F16 callback.");
            out.println();
            for (String[] candidate : PARENT_CONTEXT_OFFSETS) {
                monitor.checkCancelled();
                out.println("### Parent offset +0x" + candidate[0] + " — " + candidate[1]);
                int matches = 0;
                for (int instructionIndex = 0; instructionIndex < instructions.size(); instructionIndex++) {
                    Instruction instruction = instructions.get(instructionIndex);
                    Function owner = currentProgram.getFunctionManager()
                        .getFunctionContaining(instruction.getAddress());
                    if (owner == null || !selected.containsKey(owner.getEntryPoint())) continue;
                    if (!containsDisplacement(instruction, candidate[0])) continue;
                    matches++;
                    out.println("- " + instruction.getAddress() + " in " + owner.getName() +
                        ": " + instruction);
                    out.println("~~~asm");
                    int start = Math.max(0, instructionIndex - 10);
                    int end = Math.min(instructions.size() - 1, instructionIndex + 5);
                    for (int nearbyIndex = start; nearbyIndex <= end; nearbyIndex++) {
                        Instruction nearby = instructions.get(nearbyIndex);
                        Function nearbyOwner = currentProgram.getFunctionManager()
                            .getFunctionContaining(nearby.getAddress());
                        if (nearbyOwner != null &&
                            !owner.getEntryPoint().equals(nearbyOwner.getEntryPoint())) continue;
                        out.println(nearby.getAddress() + "  " + nearby);
                    }
                    out.println("~~~");
                }
                if (matches == 0) out.println("- No matching instruction in the selected context functions.");
                out.println("- Match count: " + matches);
                out.println();
            }

            out.println("## Raw constructor and decoder-call assembly");
            out.println();
            out.println("> These instruction listings preserve the actual base registers and displacements. They are used to distinguish same-offset fields in unrelated object types.");
            out.println();
            writeFunctionAssembly(out, "1800656e0", 500);
            writeFunctionAssembly(out, "18005e120", 350);
            writeFunctionAssembly(out, "180012530", 500);
            writeFunctionAssembly(out, "180012240", 180);
            writeFunctionAssembly(out, "1800697f0", 320);
            writeFunctionAssembly(out, "180056d60", 180);
            writeFunctionAssembly(out, "180056f40", 320);
            writeFunctionAssembly(out, "180183dc4", 100);
            writeFunctionAssembly(out, "180013c00", 180);
            writeFunctionAssembly(out, "1800bca40", 220);
            writeFunctionAssembly(out, "1800114b0", 130);
            writeFunctionAssembly(out, "180012030", 100);
            writeCallWindowsForTarget(out, "1800873a0", "180012530", 30, 10,
                "Func_47a12a73 -> FUN_180012530 (top-level model-state construction)");
            writeCallWindowsForTarget(out, "1800873a0", "1800697f0", 32, 12,
                "Func_47a12a73 -> FUN_1800697f0 (model-state population before parser initialization)");
            writeCallWindowsForTarget(out, "1800873a0", "180056d60", 32, 12,
                "Func_47a12a73 -> FUN_180056d60 (embedded parser-state initialization)");
            writeCallWindowsForTarget(out, "180056d60", "180056f40", 24, 10,
                "FUN_180056d60 -> FUN_180056f40 (optional model setup helper; not an F16 converter)");
            writeCallWindowsForTarget(out, "180012530", "180183dc4", 12, 8,
                "FUN_180012530 -> allocator (model-state allocation)");
            writeCallWindowsForTarget(out, "180060270", "1800656e0", 36, 10,
                "FUN_180060270 -> FUN_1800656e0 (typed F16 decoder entry)");
            writeCallWindowsForTarget(out, "180060270", "18005e120", 36, 10,
                "FUN_180060270 -> FUN_18005e120 (alternate typed F16 decoder entry)");
            out.println();

            out.println("## Bounded decompilation of converter and callback-owner functions");
            out.println();
            out.println("- Candidate functions: " + selected.size());
            out.println("- Decompilation cap: " + MAX_DECOMPILED_FUNCTIONS);
            out.println();

            DecompInterface decompiler = new DecompInterface();
            decompiler.setOptions(new DecompileOptions());
            decompiler.openProgram(currentProgram);
            try {
                int emittedFunctions = 0;
                for (Map.Entry<Address, Function> entry : selected.entrySet()) {
                    monitor.checkCancelled();
                    if (emittedFunctions >= MAX_DECOMPILED_FUNCTIONS) break;
                    Function function = entry.getValue();
                    out.println("### " + function.getName() + " at " + function.getEntryPoint());
                    out.println("- Body bytes: " + function.getBody().getNumAddresses());
                    DecompileResults result = decompiler.decompileFunction(function, 20, monitor);
                    if (result != null && result.decompileCompleted() &&
                        result.getDecompiledFunction() != null) {
                        out.println();
                        out.println("~~~c");
                        out.println(result.getDecompiledFunction().getC());
                        out.println("~~~");
                    } else {
                        out.println("- Decompilation unavailable: " +
                            (result == null ? "no result" : result.getErrorMessage()));
                    }
                    out.println();
                    emittedFunctions++;
                }
            } finally {
                decompiler.dispose();
            }

            out.println("## Interpretation limits");
            out.println();
            out.println("- A memory access at +0x208 is not automatically the F16 converter call.");
            out.println("- An indirect CALL using a +0x208 field must be tied to the typed-array path by data flow.");
            out.println("- The callback's concrete target, calling convention, receiver type, and lifetime");
            out.println("  remain unknown until the listed callsite and initialization paths agree.");
            out.println("- IEEE-754 binary16 conversion remains only a fallback until compared with");
            out.println("  the recovered per-model converter.");
        }
        println("S5API F16 callback trace written: " + output.getAbsolutePath());
    }

    private void writeFunctionAssembly(
        PrintWriter out,
        String entryHex,
        int maximumInstructions
    ) throws Exception {
        Address address = toAddr(entryHex);
        Function function = currentProgram.getFunctionManager().getFunctionAt(address);
        if (function == null) {
            function = currentProgram.getFunctionManager().getFunctionContaining(address);
        }
        out.println("### Function assembly at 0x" + entryHex +
            (function == null ? " (not recovered)" : " — " + function.getName()));
        out.println();
        if (function == null) {
            out.println("- Function not recovered.");
            out.println();
            return;
        }
        out.println("- Entry: " + function.getEntryPoint());
        out.println("- Body bytes: " + function.getBody().getNumAddresses());
        out.println("~~~asm");
        InstructionIterator iterator =
            currentProgram.getListing().getInstructions(function.getBody(), true);
        int count = 0;
        while (iterator.hasNext() && count < maximumInstructions) {
            monitor.checkCancelled();
            Instruction instruction = iterator.next();
            out.println(instruction.getAddress() + "  " + instruction);
            count++;
        }
        if (iterator.hasNext()) out.println("... instruction listing truncated ...");
        out.println("~~~");
        out.println();
    }

    private void writeCallWindowsForTarget(
        PrintWriter out,
        String callerHex,
        String targetHex,
        int before,
        int after,
        String title
    ) throws Exception {
        Address callerAddress = toAddr(callerHex);
        Address targetAddress = toAddr(targetHex);
        Function caller = currentProgram.getFunctionManager().getFunctionAt(callerAddress);
        Function target = currentProgram.getFunctionManager().getFunctionAt(targetAddress);
        out.println("### " + title);
        out.println();
        if (caller == null || target == null) {
            out.println("- Caller or target function not recovered.");
            out.println();
            return;
        }
        ArrayList<Instruction> body = new ArrayList<>();
        InstructionIterator iterator =
            currentProgram.getListing().getInstructions(caller.getBody(), true);
        while (iterator.hasNext()) {
            monitor.checkCancelled();
            body.add(iterator.next());
        }
        int matches = 0;
        for (int index = 0; index < body.size(); index++) {
            Instruction instruction = body.get(index);
            boolean isTargetCall = false;
            for (Reference reference : instruction.getReferencesFrom()) {
                if (reference.getReferenceType().isCall() &&
                    reference.getToAddress().equals(target.getEntryPoint())) {
                    isTargetCall = true;
                    break;
                }
            }
            if (!isTargetCall) continue;
            matches++;
            int start = Math.max(0, index - before);
            int end = Math.min(body.size() - 1, index + after);
            out.println("- Callsite: " + instruction.getAddress());
            out.println("~~~asm");
            for (int i = start; i <= end; i++) {
                Instruction nearby = body.get(i);
                out.println(nearby.getAddress() + "  " + nearby +
                    (i == index ? "  ; CALL" : ""));
            }
            out.println("~~~");
        }
        if (matches == 0) out.println("- No direct call instruction recovered.");
        out.println("- Callsite count: " + matches);
        out.println();
    }

    private boolean containsCallbackOffset(Instruction instruction) {
        return containsDisplacement(instruction, "208");
    }

    private boolean containsDisplacement(Instruction instruction, String hexOffset) {
        String text = instruction.toString().toLowerCase(Locale.ROOT).replace(" ", "");
        if (text.contains(hexOffset + "h") || text.contains("0x" + hexOffset)) return true;
        for (int i = 0; i < instruction.getNumOperands(); i++) {
            String operand = instruction.getDefaultOperandRepresentation(i)
                .toLowerCase(Locale.ROOT).replace(" ", "");
            if (operand.contains(hexOffset + "h") || operand.contains("0x" + hexOffset)) return true;
        }
        return false;
    }
}
