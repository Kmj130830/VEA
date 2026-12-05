// Focused static trace for VSM accesses to S5API owner slots 6, 10, 21, 22 and 25.
// Recognizes owner-relative slots (+0x180/+0x1a0/+0x1f8/+0x200/+0x218)
// and LEA-derived owner+0x150 table-base offsets (+0x30/+0x50/+0xa8/+0xb0/+0xc8).
// Register loads and subsequent CALL reg forms are tracked
// within a function. Candidate offsets are never treated as proof of owner
// identity without the accompanying base-register provenance.
import ghidra.app.decompiler.DecompInterface;
import ghidra.app.decompiler.DecompileOptions;
import ghidra.app.decompiler.DecompileResults;
import ghidra.app.script.GhidraScript;
import ghidra.program.model.address.Address;
import ghidra.program.model.listing.Function;
import ghidra.program.model.listing.Instruction;
import ghidra.program.model.listing.InstructionIterator;
import ghidra.program.model.symbol.ReferenceIterator;
import java.io.File;
import java.io.PrintWriter;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

public class ExportVsmS5ApiOwnerSlots extends GhidraScript {
    private static final long OWNER_TABLE_BASE_OFFSET = 0x150L;
    private static final long[] OWNER_SLOT_OFFSETS = {
        0x180L, 0x1a0L, 0x1f8L, 0x200L, 0x218L
    };
    private static final long[] TABLE_SLOT_OFFSETS = {
        0x30L, 0x50L, 0xa8L, 0xb0L, 0xc8L
    };
    private static final int WINDOW_BEFORE = 36;

    private static final class CallRecord {
        final Function caller;
        final Instruction instruction;
        final long slot;
        final String baseRegister;
        final String kind;
        CallRecord(Function caller, Instruction instruction, long slot,
                   String baseRegister, String kind) {
            this.caller = caller;
            this.instruction = instruction;
            this.slot = slot;
            this.baseRegister = baseRegister;
            this.kind = kind;
        }
    }

    private static final class MemorySlot {
        final long ownerOffset;
        final String baseRegister;
        final String kind;
        MemorySlot(long ownerOffset, String baseRegister, String kind) {
            this.ownerOffset = ownerOffset;
            this.baseRegister = baseRegister;
            this.kind = kind;
        }
    }

    @Override
    public void run() throws Exception {
        String[] args = getScriptArgs();
        if (args.length < 1) {
            throw new IllegalArgumentException(
                "Usage: ExportVsmS5ApiOwnerSlots.java <output.md>");
        }
        File output = new File(args[0]);
        if (output.getParentFile() != null) output.getParentFile().mkdirs();

        List<CallRecord> calls = new ArrayList<>();
        LinkedHashMap<Address, Function> functions = new LinkedHashMap<>();
        LinkedHashMap<Address, String> contextFunctions = new LinkedHashMap<>();
        addContextFunction(contextFunctions, "180031800", "Sequence/resource factory");
        addContextFunction(contextFunctions, "180039a80", "SequenceManager owner constructor");
        addContextFunction(contextFunctions, "18003b380", "S5API module/table loader");
        addContextFunction(contextFunctions, "180086750", "S5API export resolver");

        Function currentFunction = null;
        Map<String, String> loadedPointers = new HashMap<>();
        Map<String, String> loadedPointerSources = new HashMap<>();
        Map<String, String> tableBaseRegisters = new HashMap<>();

        InstructionIterator iterator = currentProgram.getListing().getInstructions(
            currentProgram.getMemory().getAllInitializedAddressSet(), true);
        while (iterator.hasNext()) {
            monitor.checkCancelled();
            Instruction instruction = iterator.next();
            Function containing = currentProgram.getFunctionManager()
                .getFunctionContaining(instruction.getAddress());
            if (containing != currentFunction) {
                currentFunction = containing;
                loadedPointers.clear();
                loadedPointerSources.clear();
                tableBaseRegisters.clear();
            }
            if (containing == null) continue;

            String mnemonic = instruction.getMnemonicString().toUpperCase();
            String destination = destinationRegister(instruction);

            if (instruction.getFlowType().isCall()) {
                CallRecord direct = directSlotCall(containing, instruction, tableBaseRegisters);
                if (direct != null) {
                    calls.add(direct);
                    functions.put(containing.getEntryPoint(), containing);
                } else {
                    String register = callRegister(instruction);
                    if (register != null) {
                        String loadedSlot = loadedPointers.get(register);
                        if (loadedSlot != null) {
                            long slot = Long.parseLong(loadedSlot, 16);
                            if (isTargetOwnerOffset(slot)) {
                                String pointerSource = loadedPointerSources.get(register);
                                boolean tableProvenance = pointerSource != null &&
                                    pointerSource.contains("LEA-derived +0x150-relative candidate base");
                                calls.add(new CallRecord(containing, instruction, slot,
                                    register + " loaded from " +
                                        (pointerSource == null ? "unknown memory source" : pointerSource),
                                    tableProvenance
                                        ? "register-indirect via +0x150-relative candidate base (object identity unverified)"
                                        : "register-indirect from unproven object-base offset"));
                                functions.put(containing.getEntryPoint(), containing);
                            }
                        }
                    }
                }
            }

            if ("LEA".equals(mnemonic) && destination != null) {
                tableBaseRegisters.remove(destination);
                loadedPointers.remove(destination);
                MemorySlot source = memorySlot(instruction, 1, tableBaseRegisters);
                if (source == null) {
                    // LEA reg,[base+0x150] creates the inline S5API table base.
                    String base = null;
                    long displacement = -1L;
                    for (int operand = 1; operand < instruction.getNumOperands(); operand++) {
                        Object[] objects = instruction.getOpObjects(operand);
                        for (Object object : objects) {
                            if (object instanceof ghidra.program.model.lang.Register) {
                                base = ((ghidra.program.model.lang.Register)object).getName();
                            } else if (object instanceof ghidra.program.model.scalar.Scalar) {
                                displacement = ((ghidra.program.model.scalar.Scalar)object).getUnsignedValue();
                            }
                        }
                    }
                    if (base != null && displacement == OWNER_TABLE_BASE_OFFSET) {
                        tableBaseRegisters.put(destination,
                            base + " + 0x150 (object identity unverified)");
                    } else if (base != null && displacement == 0L &&
                        tableBaseRegisters.containsKey(base)) {
                        tableBaseRegisters.put(destination, tableBaseRegisters.get(base));
                    }
                } else {
                    // LEA can propagate a previously recovered table base with
                    // a zero displacement; other LEA arithmetic is not followed.
                    if (source.ownerOffset == 0x150L) {
                        tableBaseRegisters.put(destination, source.baseRegister);
                    }
                }
            } else if ("MOV".equals(mnemonic) && destination != null) {
                loadedPointers.remove(destination);
                loadedPointerSources.remove(destination);
                tableBaseRegisters.remove(destination);
                MemorySlot memory = memorySlot(instruction, 1, tableBaseRegisters);
                if (memory != null) {
                    loadedPointers.put(destination, Long.toHexString(memory.ownerOffset));
                    loadedPointerSources.put(destination, memory.baseRegister +
                        " (" + memory.kind + ")");
                } else {
                    String sourceRegister = sourceRegister(instruction);
                    if (sourceRegister != null) {
                        String sourcePointer = loadedPointers.get(sourceRegister);
                        if (sourcePointer != null) {
                            loadedPointers.put(destination, sourcePointer);
                            loadedPointerSources.put(destination,
                                loadedPointerSources.get(sourceRegister));
                        }
                        String sourceTable = tableBaseRegisters.get(sourceRegister);
                        if (sourceTable != null) {
                            tableBaseRegisters.put(destination, sourceTable);
                        }
                    }
                }
            } else if (destination != null &&
                !"CMP".equals(mnemonic) && !"TEST".equals(mnemonic) &&
                !"PUSH".equals(mnemonic) && !"NOP".equals(mnemonic) &&
                !"CALL".equals(mnemonic) && !"JMP".equals(mnemonic)) {
                loadedPointers.remove(destination);
                loadedPointerSources.remove(destination);
                tableBaseRegisters.remove(destination);
            }
        }

        try (PrintWriter out = new PrintWriter(Files.newBufferedWriter(
                output.toPath(), StandardCharsets.UTF_8))) {
            out.println("# VSM S5API slot 6/10/21/22/25 offset-candidate trace");
            out.println();
            out.println("> Static Ghidra analysis only. VSM.dll and S5API.dll are not executed.");
            out.println();
            out.println("- Program: `" + currentProgram.getName() + "`");
            out.println("- Architecture: `" +
                currentProgram.getLanguage().getLanguageID().getIdAsString() + "`");
            out.println("- Image base: `" + currentProgram.getImageBase() + "`");
            out.println();
            out.println("## Scope and interpretation");
            out.println();
            out.println("The S5API resolver stores slot 6 / Func_5fd62874 at owner +0x180,");
            out.println("slot 10 / Func_417eec3e at owner +0x1A0, slot 21 / Func_133d38ab");
            out.println("at owner +0x1F8, slot 22 / Func_6b47c126 at owner +0x200, and");
            out.println("slot 25 / Func_92864e29 at owner +0x218. With the table at +0x150,");
            out.println("the respective table-relative offsets are +0x30/+0x50/+0xA8/+0xB0/+0xC8.");
            out.println("The scan reports either addressing form.");
            out.println();
            out.println("Those numeric offsets also occur in ordinary C++ objects and");
            out.println("interface vtables. A displacement match is a candidate only; the");
            out.println("base pointer must still be traced to the per-sequence owner created");
            out.println("by FUN_180039a80 or to its inline +0x150 table.");
            out.println();
            out.println("## Candidate indirect calls");
            out.println();
            out.println("| Candidate export by offset | Matched displacement | Caller | Entry | Call site | Base / provenance | Classification |");
            out.println("|---|---:|---|---:|---:|---|---|");
            for (CallRecord call : calls) {
                String exportName = exportNameForOwnerOffset(call.slot);
                out.printf("| `%s` | +0x%x | `%s` | `%s` | `%s` | %s | %s |%n",
                    exportName, call.slot, call.caller.getName(),
                    call.caller.getEntryPoint(), call.instruction.getAddress(),
                    escape(call.baseRegister), escape(call.kind));
            }
            if (calls.isEmpty()) {
                out.println("| - | - | no candidate calls recovered | - | - | - | - |");
            }
            out.println();

            out.println("## Exact callsite instruction windows");
            out.println();
            for (int index = 0; index < calls.size(); index++) {
                monitor.checkCancelled();
                CallRecord call = calls.get(index);
                out.println("### " + (index + 1) + ". " + call.caller.getName() +
                    " at " + call.caller.getEntryPoint() + " / " + call.instruction.getAddress());
                out.println();
                out.println("- Candidate: " + exportNameForOwnerOffset(call.slot) +
                    " (slot " + slotNumberForOwnerOffset(call.slot) + ")");
                out.println("- Call form: " + call.kind);
                out.println("- Operand provenance: " + call.baseRegister);
                out.println();
                out.println("~~~asm");
                printWindow(out, call.caller, call.instruction);
                out.println("~~~");
                out.println();
            }

            out.println("## Candidate caller decompilation");
            out.println();
            DecompInterface decompiler = new DecompInterface();
            decompiler.setOptions(new DecompileOptions());
            decompiler.openProgram(currentProgram);
            try {
                int index = 0;
                for (Function function : functions.values()) {
                    monitor.checkCancelled();
                    index++;
                    out.println("### " + index + ". " + function.getName() +
                        " at " + function.getEntryPoint());
                    out.println();
                    out.println("- Prototype: `" + prototype(function) + "`");
                    out.println("- Body bytes: " + function.getBody().getNumAddresses());
                    ReferenceIterator references =
                        currentProgram.getReferenceManager().getReferencesTo(function.getEntryPoint());
                    int referenceCount = 0;
                    while (references.hasNext() && referenceCount < 40) {
                        ghidra.program.model.symbol.Reference reference = references.next();
                        Function caller = currentProgram.getFunctionManager()
                            .getFunctionContaining(reference.getFromAddress());
                        out.println("- Xref: " +
                            (caller == null ? "<unknown>" : caller.getName() + " at " + caller.getEntryPoint()) +
                            " / " + reference.getFromAddress() + " [" + reference.getReferenceType() + "]");
                        referenceCount++;
                    }
                    DecompileResults result = decompiler.decompileFunction(function, 30, monitor);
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
                }
            } finally {
                decompiler.dispose();
            }

            out.println("## Owner lifecycle context");
            out.println();
            DecompInterface contextDecompiler = new DecompInterface();
            contextDecompiler.setOptions(new DecompileOptions());
            contextDecompiler.openProgram(currentProgram);
            try {
                for (Map.Entry<Address, String> entry : contextFunctions.entrySet()) {
                    Function function = currentProgram.getFunctionManager().getFunctionAt(entry.getKey());
                    if (function == null) continue;
                    out.println("### " + entry.getValue() + " at " + entry.getKey());
                    out.println("- Prototype: `" + prototype(function) + "`");
                    DecompileResults result = contextDecompiler.decompileFunction(function, 30, monitor);
                    if (result != null && result.decompileCompleted() &&
                        result.getDecompiledFunction() != null) {
                        out.println();
                        out.println("~~~c");
                        out.println(result.getDecompiledFunction().getC());
                        out.println("~~~");
                    }
                    out.println();
                }
            } finally {
                contextDecompiler.dispose();
            }

            out.println("## Summary");
            out.println();
            out.println("- Candidate callsites: " + calls.size());
            out.println("- Distinct candidate caller functions: " + functions.size());
            out.println("- Context functions: " + contextFunctions.size());
            int tableDerivedCalls = 0;
            for (CallRecord call : calls) {
                if (call.kind.contains("LEA-derived") || call.kind.contains("LEA-derived S5API")) {
                    tableDerivedCalls++;
                }
            }
            out.println("- LEA-derived +0x150-relative slot candidates: " + tableDerivedCalls);
            out.println("- All rows remain candidates until their base object is traced to the SequenceManager owner.");
            out.println("- Even an LEA-derived +0x150 offset is not proof until the base object is identified.");
        }
        println("VSM S5API owner-slot callsite report written: " + output.getAbsolutePath());
    }

    private void addContextFunction(Map<Address, String> target, String hex, String label) {
        target.put(toAddr(hex), label);
    }

    private CallRecord directSlotCall(
            Function caller, Instruction instruction, Map<String, String> tableBases) {
        for (int operand = 0; operand < instruction.getNumOperands(); operand++) {
            Object[] objects = instruction.getOpObjects(operand);
            String base = null;
            long displacement = -1L;
            for (Object object : objects) {
                if (object instanceof ghidra.program.model.lang.Register) {
                    base = ((ghidra.program.model.lang.Register)object).getName();
                } else if (object instanceof ghidra.program.model.scalar.Scalar) {
                    displacement = ((ghidra.program.model.scalar.Scalar)object).getUnsignedValue();
                }
            }
            long ownerOffset = normalizeOffset(displacement, base, tableBases);
            if (base != null && ownerOffset >= 0L) {
                String provenance = tableBases.containsKey(base)
                    ? tableBases.get(base) : "base register " + base + " (object identity unverified)";
                String kind = (displacement == 0x30L || displacement == 0x50L ||
                    displacement == 0xa8L || displacement == 0xb0L || displacement == 0xc8L)
                    ? "direct call via LEA-derived +0x150-relative offset (object identity unverified)"
                    : "direct call via unproven object-base offset";
                return new CallRecord(caller, instruction, ownerOffset, provenance, kind);
            }
        }
        return null;
    }

    private MemorySlot memorySlot(
            Instruction instruction, int firstOperand, Map<String, String> tableBases) {
        if (instruction.getNumOperands() <= firstOperand) return null;
        for (int operand = firstOperand; operand < instruction.getNumOperands(); operand++) {
            Object[] objects = instruction.getOpObjects(operand);
            String base = null;
            long displacement = -1L;
            for (Object object : objects) {
                if (object instanceof ghidra.program.model.lang.Register) {
                    base = ((ghidra.program.model.lang.Register)object).getName();
                } else if (object instanceof ghidra.program.model.scalar.Scalar) {
                    displacement = ((ghidra.program.model.scalar.Scalar)object).getUnsignedValue();
                }
            }
            long ownerOffset = normalizeOffset(displacement, base, tableBases);
            if (base != null && ownerOffset >= 0L) {
                String kind = (displacement == 0x30L || displacement == 0x50L ||
                    displacement == 0xa8L || displacement == 0xb0L || displacement == 0xc8L)
                    ? "LEA-derived +0x150-relative candidate base"
                    : "unproven object-base offset";
                return new MemorySlot(ownerOffset, base, kind);
            }
        }
        return null;
    }

    private boolean isTargetOwnerOffset(long offset) {
        for (long candidate : OWNER_SLOT_OFFSETS) if (candidate == offset) return true;
        return false;
    }

    private String exportNameForOwnerOffset(long offset) {
        if (offset == 0x180L) return "Func_5fd62874";
        if (offset == 0x1a0L) return "Func_417eec3e";
        if (offset == 0x1f8L) return "Func_133d38ab";
        if (offset == 0x200L) return "Func_6b47c126";
        if (offset == 0x218L) return "Func_92864e29";
        return "unknown";
    }

    private String slotNumberForOwnerOffset(long offset) {
        if (offset == 0x180L) return "6";
        if (offset == 0x1a0L) return "10";
        if (offset == 0x1f8L) return "21";
        if (offset == 0x200L) return "22";
        if (offset == 0x218L) return "25";
        return "?";
    }

    private long normalizeOffset(long displacement, String base, Map<String, String> tableBases) {
        for (long ownerOffset : OWNER_SLOT_OFFSETS) {
            if (displacement == ownerOffset) return ownerOffset;
        }
        if (base != null && tableBases.containsKey(base)) {
            if (displacement == TABLE_SLOT_OFFSETS[0]) return 0x180L;
            if (displacement == TABLE_SLOT_OFFSETS[1]) return 0x1a0L;
            if (displacement == TABLE_SLOT_OFFSETS[2]) return 0x1f8L;
            if (displacement == TABLE_SLOT_OFFSETS[3]) return 0x200L;
            if (displacement == TABLE_SLOT_OFFSETS[4]) return 0x218L;
        }
        return -1L;
    }

    private String destinationRegister(Instruction instruction) {
        if (instruction.getNumOperands() < 1) return null;
        for (Object object : instruction.getOpObjects(0)) {
            if (object instanceof ghidra.program.model.lang.Register) {
                return ((ghidra.program.model.lang.Register)object).getName();
            }
        }
        return null;
    }

    private String sourceRegister(Instruction instruction) {
        if (instruction.getNumOperands() < 2) return null;
        for (int operand = 1; operand < instruction.getNumOperands(); operand++) {
            for (Object object : instruction.getOpObjects(operand)) {
                if (object instanceof ghidra.program.model.lang.Register) {
                    return ((ghidra.program.model.lang.Register)object).getName();
                }
            }
        }
        return null;
    }

    private String callRegister(Instruction instruction) {
        return destinationRegister(instruction);
    }

    private void printWindow(PrintWriter out, Function function, Instruction target) {
        InstructionIterator instructions =
            currentProgram.getListing().getInstructions(function.getBody(), true);
        ArrayDeque<Instruction> previous = new ArrayDeque<>();
        while (instructions.hasNext()) {
            Instruction instruction = instructions.next();
            if (instruction.getAddress().equals(target.getAddress())) {
                for (Instruction item : previous) {
                    out.println(item.getAddress() + "  " + item.toString());
                }
                out.println(target.getAddress() + "  " + target.toString());
                return;
            }
            previous.addLast(instruction);
            while (previous.size() > WINDOW_BEFORE) previous.removeFirst();
        }
        out.println("Callsite instruction not found in containing function body.");
    }

    private String prototype(Function function) {
        StringBuilder builder = new StringBuilder();
        builder.append(function.getReturnType().getDisplayName())
            .append(" ").append(function.getName()).append("(");
        ghidra.program.model.listing.Parameter[] parameters = function.getParameters();
        for (int index = 0; index < parameters.length; index++) {
            if (index > 0) builder.append(", ");
            builder.append(parameters[index].getDataType().getDisplayName())
                .append(" ").append(parameters[index].getName());
        }
        if (function.hasVarArgs()) {
            if (parameters.length > 0) builder.append(", ");
            builder.append("...");
        }
        return builder.append(")").toString();
    }

    private String escape(String value) {
        return value.replace("|", "\\|").replace("\n", " ");
    }
}
