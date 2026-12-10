// Focused static trace for S5API frame-stage records, ring allocation,
// and fast-exp activation callsites. No target code is executed.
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

public class ExportS5FrameStageTrace extends GhidraScript {
    // Exact four-byte type-3 markers compared by FUN_18005e120 and FUN_1800656e0.
    private static final String[] TYPE3_MARKER_ADDRESSES = {
        "18019b770", "18019b778"
    };
    private static final String[] TARGETS = {
        "180060270", // frame-state and stage-record constructor
        "180056d60", // VSM phone-feature layout and nested frame-state setup
        "180056f40", // optional VSM frame-state side preparation
        "180057880", // nested VSM frame-state constructor
        "18004f660", // top-level frame runtime setup
        "180025d60", // model property-key resolver used by the render initializer
        "180021ea0", // model property-key resolver used by the frame initializer
        "180023760", // model property-key resolver used by the frame initializer
        "180023a20", // frame feature callback/state factory
        "180047990", // typed scalar property reader
        "180047820", // indexed scalar property reader
        "18004d0d0", // nested frame option/descriptor loader
        "18001acc0", // hashed model-key formatter
        "18005cba0", // history-ring workspace allocator
        "18001e360", // nested descriptor/operator constructor helper
        "180073c20", // typed-array BlockMatrix16/32 factory
        "180073cb0", // BlockMatrix bank-array allocator
        "18005e120", // stage side-input materializer
        "1800656e0", // stage subobject/descriptor helper
        "180054b50", // native typed half/float conversion and row layout helper
        "18000f5f0", // typed tensor payload decoder
        "18004f220", // BlockMatrix16 initialization vtable target
        "180078930", // BlockMatrix16 operator vtable +0x18
        "1800788e0", // BlockMatrix16 operator vtable +0x20
        "180071f90", // BlockMatrix16 operator vtable +0x28
        "180072870", // BlockMatrix16 operator vtable +0x30
        "18004f0a0", // BlockMatrix32 initialization vtable target
        "1800787d0", // BlockMatrix32 operator vtable +0x18
        "180078750", // BlockMatrix32 operator vtable +0x20
        "180071ac0", // BlockMatrix32 operator vtable +0x28
        "1800723b0", // BlockMatrix32 operator vtable +0x30
        "18004d660", // initial frame feature width
        "18003be50", // fast-exp approximation
        "18003ab70", // outer timed-phone frame-loop owner and caller of frame preparation
        "180076080", // frame-state preparation
        "180077520", // branch-indexed vector projection
        "18005df50", // first projection/table setup called by FUN_180057880
        "180065510", // final projection/table setup called by FUN_180057880
        "18002ad50", // frame-state caller with optional vector projection
        "18002b080", // alternate frame-state caller with vector projection
        "18003e920", // separate Gaussian pitch-tail frame route
        "18004f2d0", // initialize BlockMatrix DSP callback context
        "180013830", // DSP context subobject constructor
        "180013c00", // adjacent DSP context subobject constructor
        "180011680", // frame feature context subobject initializer
        "180011e80", // alternate frame feature context initializer
        "18003cbe0", // CPU capability selector used by the DSP context
        // BlockMatrix32: vtable +0x30 (AVX2, SSE and scalar fallback families).
        "1800a65f0", "1800a6c70", "1800a7790",
        "180072b50", "180072b70", "180072b90",
        "1800a4c80", "1800a4fe0", "1800a52e0",
        // BlockMatrix32: vtable +0x28 (AVX2 and scalar fallback families).
        "1800a7e60", "1800a81c0", "1800a87d0",
        "1800735e0", "180073600", "180073620",
        "1800a5370", "1800a5650", "1800a56c0",
        // BlockMatrix16: vtable +0x30 (AVX2-family kernels).
        "1800a6790", "1800a6f90", "1800a7c60",
        // BlockMatrix16: vtable +0x28 (AVX2-family kernels).
        "1800a7ff0", "1800a84d0", "1800a8c70"
    };

    private static final String[] MATRIX_FACTORY_CALLS = {
        "1800617fc", "180061a82", "180061dff",
        "1800626d4", "1800630a3", "180063520"
    };

    private final LinkedHashMap<Address, Function> selected = new LinkedHashMap<>();

    @Override
    public void run() throws Exception {
        String[] args = getScriptArgs();
        if (args.length < 1) throw new IllegalArgumentException(
            "Usage: ExportS5FrameStageTrace.java <output.md>");
        File output = new File(args[0]);
        if (output.getParentFile() != null) output.getParentFile().mkdirs();

        try (PrintWriter out = new PrintWriter(Files.newBufferedWriter(
                output.toPath(), StandardCharsets.UTF_8))) {
            out.println("# S5API frame-stage focused static trace");
            out.println();
            out.println("> Ghidra static analysis only; no target code is executed.");
            out.println();
            out.println("- Program: " + currentProgram.getName());
            out.println("- Language: " + currentProgram.getLanguage().getLanguageID());
            out.println("- Image base: " + currentProgram.getImageBase());
            out.println();

            out.println("## Type-3 side-input marker bytes");
            out.println();
            out.println("These four-byte constants are compared by FUN_18005e120 and FUN_1800656e0");
            out.println("before selecting their typed-string conversion branch.");
            out.println();
            out.println("| Address | Bytes (hex) | ASCII |");
            out.println("|---:|---|---|");
            for (String hex : TYPE3_MARKER_ADDRESSES) {
                monitor.checkCancelled();
                byte[] marker = new byte[4];
                StringBuilder hexBytes = new StringBuilder();
                StringBuilder ascii = new StringBuilder();
                try {
                    currentProgram.getMemory().getBytes(toAddr(hex), marker);
                    for (int i = 0; i < marker.length; i++) {
                        if (i > 0) hexBytes.append(' ');
                        int value = marker[i] & 0xff;
                        hexBytes.append(String.format("%02x", value));
                        ascii.append(value >= 0x20 && value <= 0x7e ? (char)value : '.');
                    }
                    out.println("| " + hex + " | `" + hexBytes + "` | `" + ascii + "` |");
                } catch (Exception exception) {
                    out.println("| " + hex + " | unreadable | " + exception.getMessage() + " |");
                }
            }
            out.println();
            out.println("## Target functions");
            out.println();
            out.println("| Address | Function | Body bytes |");
            out.println("|---:|---|---:|");
            for (String hex : TARGETS) {
                monitor.checkCancelled();
                Function function = functionAt(hex);
                if (function == null) {
                    out.printf("| %s | not recovered | - |%n", hex);
                    continue;
                }
                selected.put(function.getEntryPoint(), function);
                out.printf("| %s | %s | %d |%n",
                    hex, function.getName(), function.getBody().getNumAddresses());
            }
            out.println();

            out.println("## Direct callsites between frame-stage helpers");
            out.println();
            out.println("| Target | Caller | Call site |");
            out.println("|---:|---|---:|");
            for (String hex : TARGETS) {
                Address address = toAddr(hex);
                ReferenceIterator refs = currentProgram.getReferenceManager()
                    .getReferencesTo(address);
                while (refs.hasNext()) {
                    monitor.checkCancelled();
                    Reference ref = refs.next();
                    if (!ref.getReferenceType().isCall()) continue;
                    Function caller = currentProgram.getFunctionManager()
                        .getFunctionContaining(ref.getFromAddress());
                    if (caller == null) continue;
                    out.printf("| %s | %s at %s | %s |%n",
                        address, caller.getName(), caller.getEntryPoint(),
                        ref.getFromAddress());
                    if (!selected.containsKey(caller.getEntryPoint())) {
                        selected.put(caller.getEntryPoint(), caller);
                    }
                }
            }
            out.println();

            out.println("## Fast-exp callsite instruction windows");
            out.println();
            out.println("Each window includes the 16 instructions immediately before the call");
            out.println("and 5 after it. This captures register setup, including XMM0.");
            out.println();
            Address expAddress = toAddr("18003be50");
            ReferenceIterator expRefs =
                currentProgram.getReferenceManager().getReferencesTo(expAddress);
            int expCalls = 0;
            while (expRefs.hasNext()) {
                monitor.checkCancelled();
                Reference ref = expRefs.next();
                if (!ref.getReferenceType().isCall()) continue;
                Function caller = currentProgram.getFunctionManager()
                    .getFunctionContaining(ref.getFromAddress());
                if (caller == null) continue;
                ArrayList<Instruction> instructions = instructionsOf(caller);
                int callIndex = -1;
                for (int i = 0; i < instructions.size(); i++) {
                    if (instructions.get(i).getAddress().equals(ref.getFromAddress())) {
                        callIndex = i;
                        break;
                    }
                }
                if (callIndex < 0) continue;
                expCalls++;
                out.println("### " + caller.getName() + " at " +
                    caller.getEntryPoint() + ", call " + ref.getFromAddress());
                out.println();
                out.println("| Address | Instruction |");
                out.println("|---:|---|");
                int begin = Math.max(0, callIndex - 16);
                int end = Math.min(instructions.size(), callIndex + 6);
                for (int i = begin; i < end; i++) {
                    Instruction instruction = instructions.get(i);
                    out.printf("| %s | `%s` |%n",
                        instruction.getAddress(), instruction.toString());
                }
                out.println();
            }
            if (expCalls == 0) out.println("- No direct fast-exp call references recovered.\n");

            out.println("## Matrix-factory callsite instruction windows");
            out.println();
            out.println("These windows preserve register and stack-argument setup before each call");
            out.println("to FUN_18001e360 inside FUN_180060270.");
            out.println();
            for (String hex : MATRIX_FACTORY_CALLS) {
                monitor.checkCancelled();
                Function caller = functionAt("180060270");
                ArrayList<Instruction> instructions = instructionsOf(caller);
                int callIndex = -1;
                Address callAddress = toAddr(hex);
                for (int i = 0; i < instructions.size(); i++) {
                    if (instructions.get(i).getAddress().equals(callAddress)) {
                        callIndex = i;
                        break;
                    }
                }
                out.println("### Call " + hex);
                out.println();
                if (callIndex < 0) {
                    out.println("- Call instruction not found at requested address.");
                    out.println();
                    continue;
                }
                out.println("| Address | Instruction |");
                out.println("|---:|---|");
                int begin = Math.max(0, callIndex - 28);
                int end = Math.min(instructions.size(), callIndex + 3);
                for (int i = begin; i < end; i++) {
                    Instruction instruction = instructions.get(i);
                    out.printf("| %s | `%s` |%n",
                        instruction.getAddress(), instruction.toString());
                }
                out.println();
            }

            out.println("## All callsite instruction windows in FUN_180076080");
            out.println();
            out.println("Every call instruction is preserved because optimized x64 code may");
            out.println("load a vtable slot into a register before issuing the indirect call.");
            out.println();
            Function frameExecutor = functionAt("180076080");
            int frameCallCount = 0;
            if (frameExecutor != null) {
                ArrayList<Instruction> instructions = instructionsOf(frameExecutor);
                for (int i = 0; i < instructions.size(); i++) {
                    monitor.checkCancelled();
                    Instruction instruction = instructions.get(i);
                    if (!"CALL".equalsIgnoreCase(instruction.getMnemonicString())) {
                        continue;
                    }
                    frameCallCount++;
                    out.println("### Call " + frameCallCount + " at " + instruction.getAddress());
                    out.println();
                    out.println("| Address | Instruction |");
                    out.println("|---:|---|");
                    int begin = Math.max(0, i - 24);
                    int finish = Math.min(instructions.size(), i + 5);
                    for (int j = begin; j < finish; j++) {
                        Instruction item = instructions.get(j);
                        out.printf("| %s | `%s` |%n", item.getAddress(), item.toString());
                    }
                    out.println();
                }
            }
            if (frameCallCount == 0) {
                out.println("- No call instructions recovered for FUN_180076080.");
                out.println();
            }

            out.println("## FUN_18003ab70 outer frame-loop callsites");
            out.println();
            out.println("This section captures the caller-side argument setup for the frame executor.");
            out.println("The call list includes indirect calls as well as direct calls; only an exact");
            out.println("reference to FUN_180076080 is marked as a direct frame-executor call.");
            out.println();
            Function timedFrameOwner = functionAt("18003ab70");
            Function frameExecutorTarget = functionAt("180076080");
            Address frameExecutorEntry = frameExecutorTarget == null
                ? toAddr("180076080") : frameExecutorTarget.getEntryPoint();
            if (timedFrameOwner == null) {
                out.println("- FUN_18003ab70 was not recovered.");
                out.println();
            } else {
                ArrayList<Instruction> ownerInstructions = instructionsOf(timedFrameOwner);
                ArrayList<Integer> directFrameCalls = new ArrayList<>();
                out.println("### Call instruction inventory");
                out.println();
                out.println("| Address | Instruction | Direct target references |");
                out.println("|---:|---|---|");
                for (int i = 0; i < ownerInstructions.size(); i++) {
                    monitor.checkCancelled();
                    Instruction instruction = ownerInstructions.get(i);
                    if (!"CALL".equalsIgnoreCase(instruction.getMnemonicString())) continue;
                    StringBuilder targets = new StringBuilder();
                    boolean directFrameCall = false;
                    for (Reference reference : instruction.getReferencesFrom()) {
                        if (!reference.getReferenceType().isCall()) continue;
                        if (targets.length() > 0) targets.append(", ");
                        targets.append(reference.getToAddress());
                        if (reference.getToAddress().equals(frameExecutorEntry)) {
                            directFrameCall = true;
                        }
                    }
                    if (directFrameCall) directFrameCalls.add(i);
                    out.printf("| %s | `%s` | %s |%n",
                        instruction.getAddress(), instruction.toString(),
                        targets.length() == 0 ? "indirect/unresolved" : targets.toString());
                }
                out.println();
                if (directFrameCalls.isEmpty()) {
                    out.println("- No direct call reference to FUN_180076080 was recovered inside FUN_18003ab70.");
                    out.println("- The call inventory above preserves candidate indirect dispatch sites for manual inspection.");
                    out.println();
                } else {
                    int detailIndex = 0;
                    for (Integer callIndex : directFrameCalls) {
                        monitor.checkCancelled();
                        Instruction callInstruction = ownerInstructions.get(callIndex);
                        out.println("### Direct FUN_180076080 call " + (++detailIndex) +
                            " at " + callInstruction.getAddress());
                        out.println();
                        out.println("| Address | Instruction |");
                        out.println("|---:|---|");
                        int begin = Math.max(0, callIndex - 32);
                        int finish = Math.min(ownerInstructions.size(), callIndex + 9);
                        for (int i = begin; i < finish; i++) {
                            Instruction instruction = ownerInstructions.get(i);
                            out.printf("| %s | `%s` |%n",
                                instruction.getAddress(), instruction.toString());
                        }
                        out.println();
                    }
                }
            }

            out.println("## BlockMatrix vtable candidates from constructor references");
            out.println();
            out.println("The constructor decompiler names BlockMatrix16/32 vftables, but those");
            out.println("vftables may not have named symbols. This scan follows data references");
            out.println("from FUN_18001e360 and keeps only read-only tables with multiple");
            out.println("entries that resolve to executable functions.");
            out.println();
            out.println("| Vtable candidate | Reference site | Read-only block | Executable entries |");
            out.println("|---:|---:|---|---:|");
            java.util.LinkedHashMap<Address, Address> vtableCandidates =
                new java.util.LinkedHashMap<>();
            Function matrixConstructor = functionAt("18001e360");
            if (matrixConstructor != null) {
                InstructionIterator matrixInstructions = currentProgram.getListing()
                    .getInstructions(matrixConstructor.getBody(), true);
                while (matrixInstructions.hasNext()) {
                    monitor.checkCancelled();
                    Instruction instruction = matrixInstructions.next();
                    for (Reference reference : instruction.getReferencesFrom()) {
                        Address target = reference.getToAddress();
                        if (target == null || !currentProgram.getMemory().contains(target)) continue;
                        ghidra.program.model.mem.MemoryBlock block =
                            currentProgram.getMemory().getBlock(target);
                        if (block == null || block.isExecute()) continue;
                        int executablePointers = 0;
                        for (int offset = 0; offset <= 0x50; offset += 8) {
                            try {
                                long pointer = currentProgram.getMemory().getLong(target.add(offset));
                                if (pointer == 0L) continue;
                                Address functionAddress = toAddr(Long.toHexString(pointer));
                                Function function = currentProgram.getFunctionManager()
                                    .getFunctionAt(functionAddress);
                                if (function == null) {
                                    function = currentProgram.getFunctionManager()
                                        .getFunctionContaining(functionAddress);
                                }
                                if (function != null) executablePointers++;
                            } catch (Exception ignored) {
                                // Non-pointer data is expected for most referenced constants.
                            }
                        }
                        if (executablePointers >= 3 &&
                            !vtableCandidates.containsKey(target)) {
                            vtableCandidates.put(target, instruction.getAddress());
                        }
                    }
                }
            }

            int candidateNumber = 0;
            for (java.util.Map.Entry<Address, Address> candidate :
                    vtableCandidates.entrySet()) {
                monitor.checkCancelled();
                Address vtableAddress = candidate.getKey();
                Address referenceSite = candidate.getValue();
                ghidra.program.model.symbol.Symbol vtableSymbol =
                    currentProgram.getSymbolTable().getPrimarySymbol(vtableAddress);
                String name = vtableSymbol == null ? "unnamed" : vtableSymbol.getName();
                ghidra.program.model.mem.MemoryBlock block =
                    currentProgram.getMemory().getBlock(vtableAddress);
                out.printf("| %s (%s) | %s | %s | ", vtableAddress, name,
                    referenceSite, block == null ? "unknown" : block.getName());
                int executablePointers = 0;
                for (int offset = 0; offset <= 0x50; offset += 8) {
                    try {
                        long pointer = currentProgram.getMemory().getLong(vtableAddress.add(offset));
                        if (pointer == 0L) continue;
                        Address targetAddress = toAddr(Long.toHexString(pointer));
                        Function targetFunction = currentProgram.getFunctionManager()
                            .getFunctionAt(targetAddress);
                        if (targetFunction == null) {
                            targetFunction = currentProgram.getFunctionManager()
                                .getFunctionContaining(targetAddress);
                        }
                        String targetName = targetFunction == null
                            ? "not recovered" : targetFunction.getName();
                        if (targetFunction != null) executablePointers++;
                        out.printf("%n| %s | %s | +0x%02x | %s | %s |",
                            name, vtableAddress, offset, targetAddress, targetName);
                        if (targetFunction != null &&
                            !selected.containsKey(targetFunction.getEntryPoint())) {
                            selected.put(targetFunction.getEntryPoint(), targetFunction);
                        }
                    } catch (Exception exception) {
                        out.printf("%n| %s | %s | +0x%02x | unreadable | %s |",
                            name, vtableAddress, offset, exception.getMessage());
                    }
                }
                out.println();
                out.println();
                candidateNumber++;
            }
            if (candidateNumber == 0) {
                out.println("- No pointer table was recovered from read-only data references.");
                out.println();
            }

            DecompInterface decompiler = new DecompInterface();
            decompiler.setOptions(new DecompileOptions());
            decompiler.openProgram(currentProgram);
            try {
                out.println("## Selected function decompilation");
                out.println();
                int index = 0;
                for (Function function : selected.values()) {
                    monitor.checkCancelled();
                    out.println("### " + (++index) + ". " + function.getName() +
                        " at " + function.getEntryPoint());
                    out.println();
                    out.println("- Prototype: " + function.getReturnType().getDisplayName() +
                        " " + function.getName() + "(" + parameters(function) + ")");
                    out.println("- Body bytes: " + function.getBody().getNumAddresses());
                    DecompileResults result = decompiler.decompileFunction(
                        function, 45, monitor);
                    if (result != null && result.decompileCompleted() &&
                        result.getDecompiledFunction() != null) {
                        out.println();
                        out.println("```c");
                        out.println(result.getDecompiledFunction().getC());
                        out.println("```");
                    } else {
                        out.println();
                        out.println("Decompilation unavailable: " +
                            (result == null ? "no result" : result.getErrorMessage()));
                    }
                    out.println();
                }
            } finally {
                decompiler.dispose();
            }
        }
        println("Focused frame-stage trace written: " + output.getAbsolutePath());
    }

    private Function functionAt(String hex) {
        Address address = toAddr(hex);
        Function function = currentProgram.getFunctionManager().getFunctionAt(address);
        if (function == null) {
            function = currentProgram.getFunctionManager().getFunctionContaining(address);
        }
        return function;
    }

    private ArrayList<Instruction> instructionsOf(Function function) throws Exception {
        ArrayList<Instruction> instructions = new ArrayList<>();
        InstructionIterator iterator = currentProgram.getListing()
            .getInstructions(function.getBody(), true);
        while (iterator.hasNext()) {
            monitor.checkCancelled();
            instructions.add(iterator.next());
        }
        return instructions;
    }

    private String parameters(Function function) {
        StringBuilder result = new StringBuilder();
        ghidra.program.model.listing.Parameter[] parameters = function.getParameters();
        for (int i = 0; i < parameters.length; i++) {
            if (i > 0) result.append(", ");
            result.append(parameters[i].getDataType().getDisplayName())
                .append(" ").append(parameters[i].getName());
        }
        if (function.hasVarArgs()) {
            if (result.length() > 0) result.append(", ");
            result.append("...");
        }
        return result.toString();
    }
}
