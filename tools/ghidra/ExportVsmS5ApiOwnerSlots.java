// Focused static trace for VSM accesses to S5API owner slots 6 and 10.
// It records direct memory-indirect calls and register-indirect calls whose
// function pointer was previously loaded from owner-relative +0x180/+0x1A0.
// A displacement match is a candidate only: object provenance is reported
// separately and is never inferred from the offset alone.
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
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

public class ExportVsmS5ApiOwnerSlots extends GhidraScript {
    private static final long[] SLOT_OFFSETS = {0x180L, 0x1a0L};
    private static final int WINDOW_BEFORE = 36;
    private static final int MAX_CANDIDATE_FUNCTIONS = 100;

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
            }
            if (containing == null) continue;

            String mnemonic = instruction.getMnemonicString().toUpperCase();
            String destination = destinationRegister(instruction);
            if (instruction.getFlowType().isCall()) {
                CallRecord direct = directSlotCall(containing, instruction);
                if (direct != null) {
                    calls.add(direct);
                    functions.put(containing.getEntryPoint(), containing);
                } else {
                    String register = callRegister(instruction);
                    if (register != null && loadedPointers.containsKey(register)) {
                        long slot = Long.parseLong(loadedPointers.get(register), 16);
                        calls.add(new CallRecord(containing, instruction, slot,
                            "loaded into " + register, "register-indirect after MOV load"));
                        functions.put(containing.getEntryPoint(), containing);
                    }
                }
            }

            if ("MOV".equals(mnemonic) && destination != null) {
                String sourceRegister = null;
                String memoryBase = null;
                long memorySlot = -1L;
                for (int operand = 1; operand < instruction.getNumOperands(); operand++) {
                    Object[] objects = instruction.getOpObjects(operand);
                    boolean hasMemoryRegister = false;
                    long candidateSlot = -1L;
                    String candidateBase = null;
                    for (Object object : objects) {
                        if (object instanceof ghidra.program.model.lang.Register) {
                            candidateBase = ((ghidra.program.model.lang.Register)object).getName();
                            hasMemoryRegister = true;
                        } else if (object instanceof ghidra.program.model.scalar.Scalar) {
                            long value = ((ghidra.program.model.scalar.Scalar)object).getUnsignedValue();
                            if (isTrackedSlot(value)) candidateSlot = value;
                        }
                    }
                    if (hasMemoryRegister && candidateSlot >= 0L) {
                        memoryBase = candidateBase;
                        memorySlot = candidateSlot;
                        break;
                    }
                    for (Object object : objects) {
                        if (object instanceof ghidra.program.model.lang.Register) {
                            String source = ((ghidra.program.model.lang.Register)object).getName();
                            if (loadedPointers.containsKey(source)) sourceRegister = source;
                        }
                    }
                }
                loadedPointers.remove(destination);
                if (memorySlot >= 0L) {
                    loadedPointers.put(destination, Long.toHexString(memorySlot));
                } else if (sourceRegister != null) {
                    loadedPointers.put(destination, loadedPointers.get(sourceRegister));
                }
            } else if (destination != null &&
                !"CMP".equals(mnemonic) && !"TEST".equals(mnemonic) &&
                !"PUSH".equals(mnemonic) && !"NOP".equals(mnemonic) &&
                !"CALL".equals(mnemonic) && !"JMP".equals(mnemonic)) {
                loadedPointers.remove(destination);
            }
        }

        try (PrintWriter out = new PrintWriter(Files.newBufferedWriter(
                output.toPath(), StandardCharsets.UTF_8))) {
            out.println("# VSM S5API owner-slot 6/10 callsite trace");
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
            out.println("The S5API resolver stores slot 6 / Func_5fd62874 at owner +0x180 and");
            out.println("slot 10 / Func_417eec3e at owner +0x1A0. Those offsets also occur in");
            out.println("ordinary C++ objects and interface vtables. Every result below is a");
            out.println("candidate until the base pointer is traced to the per-sequence owner");
            out.println("created by FUN_180039a80 or to its +0x150 function table.");
            out.println();
            out.println("The scan includes direct CALL [base + slot] instructions and");
            out.println("CALL register instructions only when the register was previously");
            out.println("loaded from [base + slot] by a MOV in the same function.");
            out.println();
            out.println("## Candidate indirect calls");
            out.println();
            out.println("| Candidate export | Owner offset | Caller | Entry | Call site | Base / provenance | Classification |");
            out.println("|---|---:|---|---:|---:|---|---|");
            for (CallRecord call : calls) {
                String exportName = call.slot == 0x180L ? "Func_5fd62874" : "Func_417eec3e";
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
                out.println("- Candidate: " +
                    (call.slot == 0x180L ? "Func_5fd62874 (slot 6)" : "Func_417eec3e (slot 10)"));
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
                        Reference reference = references.next();
                        Function caller = currentProgram.getFunctionManager()
                            .getFunctionContaining(reference.getFromAddress());
                        out.println("- Xref: " +
                            (caller == null ? "<unknown>" : caller.getName() + " at " + caller.getEntryPoint()) +
                            " / " + reference.getFromAddress() + " [" + reference.getReferenceType() + "]");
                        referenceCount++;
                    }
                    DecompileResults result = decompiler.decompileFunction(function, 35, monitor);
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
            for (Map.Entry<Address, String> entry : contextFunctions.entrySet()) {
                Function function = currentProgram.getFunctionManager().getFunctionAt(entry.getKey());
                if (function == null) continue;
                out.println("### " + entry.getValue() + " at " + entry.getKey());
                out.println("- Prototype: `" + prototype(function) + "`");
                DecompInterface contextDecompiler = new DecompInterface();
                contextDecompiler.setOptions(new DecompileOptions());
                contextDecompiler.openProgram(currentProgram);
                try {
                    DecompileResults result = contextDecompiler.decompileFunction(function, 30, monitor);
                    if (result != null && result.decompileCompleted() &&
                        result.getDecompiledFunction() != null) {
                        out.println();
                        out.println("~~~c");
                        out.println(result.getDecompiledFunction().getC());
                        out.println("~~~");
                    }
                } finally {
                    contextDecompiler.dispose();
                }
                out.println();
            }

            out.println("## Summary");
            out.println();
            out.println("- Candidate callsites: " + calls.size());
            out.println("- Distinct candidate caller functions: " + functions.size());
            out.println("- Context functions: " + contextFunctions.size());
            out.println("- A matching displacement alone is not proof of S5API owner identity.");
        }
        println("VSM S5API owner-slot callsite report written: " + output.getAbsolutePath());
    }

    private void addContextFunction(Map<Address, String> target, String hex, String label) {
        Address address = toAddr(hex);
        target.put(address, label);
    }

    private CallRecord directSlotCall(Function caller, Instruction instruction) {
        for (int operand = 0; operand < instruction.getNumOperands(); operand++) {
            boolean hasBase = false;
            String base = null;
            long slot = -1L;
            for (Object object : instruction.getOpObjects(operand)) {
                if (object instanceof ghidra.program.model.lang.Register) {
                    base = ((ghidra.program.model.lang.Register)object).getName();
                    hasBase = true;
                } else if (object instanceof ghidra.program.model.scalar.Scalar) {
                    long value = ((ghidra.program.model.scalar.Scalar)object).getUnsignedValue();
                    if (isTrackedSlot(value)) slot = value;
                }
            }
            if (hasBase && slot >= 0L) {
                return new CallRecord(caller, instruction, slot, base,
                    "direct memory-indirect CALL [base + offset]");
            }
        }
        return null;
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

    private String callRegister(Instruction instruction) {
        if (instruction.getNumOperands() < 1) return null;
        for (Object object : instruction.getOpObjects(0)) {
            if (object instanceof ghidra.program.model.lang.Register) {
                return ((ghidra.program.model.lang.Register)object).getName();
            }
        }
        return null;
    }

    private boolean isTrackedSlot(long value) {
        for (long slot : SLOT_OFFSETS) if (slot == value) return true;
        return false;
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
