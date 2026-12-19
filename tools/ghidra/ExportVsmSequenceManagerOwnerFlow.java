// Trace the concrete SequenceManager "this" pointer into direct helper
// calls and check whether reachable methods read/call all 28 resolved S5API export slots.
// Static Ghidra analysis only; no vendor code is executed.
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
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

public class ExportVsmSequenceManagerOwnerFlow extends GhidraScript {
    private static final String[] ARG_REGISTERS = {"RCX", "RDX", "R8", "R9"};
    private static final long SEQUENCE_MANAGER_VFTABLE = 0x18035b358L;
    private static final int SEQUENCE_MANAGER_VFTABLE_SLOTS = 54;
    // Resolver order from FUN_180086750 / docs/S5API_VSM_ABI_MAP.md.
    // The module handle is at owner +0x150; function slot 0 begins at +0x158.
    private static final String[] S5API_EXPORT_NAMES = {
        "Func_4cd84bb7", "Func_7b0b2f07", "Func_ab21a6d2", "Func_9cbce37f",
        "Func_cfc85a30", "Func_5fd62874", "Func_68617beb", "Func_95d13855",
        "Func_efe389ac", "Func_417eec3e", "Func_236a1ecf", "Func_95031259",
        "Func_52f85f15", "Func_2db29822", "Func_47a12a73", "Func_2c6cd280",
        "Func_34c88d60", "Func_b8d5dd29", "Func_e7f8fafc", "Func_b2d96da8",
        "Func_133d38ab", "Func_6b47c126", "Func_0425ac3f", "Func_a5e8ddbb",
        "Func_92864e29", "Func_0ecc5890", "Func_2c8b9800", "Func_2b8131bb"
    };
    private static final int MAX_FUNCTION_STATES = 800;
    private static final int MAX_CALL_DEPTH = 5;
    private static final int WINDOW_BEFORE = 28;

    private static final class State {
        final Function function;
        final LinkedHashMap<String, Long> ownerParameters;
        final int depth;
        State(Function function, Map<String, Long> parameters, int depth) {
            this.function = function;
            this.ownerParameters = new LinkedHashMap<>(parameters);
            this.depth = depth;
        }
        String key() {
            return function.getEntryPoint().toString() + "|" + ownerParameters.toString();
        }
    }

    private static final class MemoryOperand {
        final String base;
        final long displacement;
        MemoryOperand(String base, long displacement) {
            this.base = base;
            this.displacement = displacement;
        }
    }

    private static final class Candidate {
        final Function caller;
        final Instruction instruction;
        final long ownerOffset;
        final String form;
        final String ownerBase;
        Candidate(Function caller, Instruction instruction, long ownerOffset,
                  String form, String ownerBase) {
            this.caller = caller;
            this.instruction = instruction;
            this.ownerOffset = ownerOffset;
            this.form = form;
            this.ownerBase = ownerBase;
        }
    }

    private static final class Edge {
        final Function caller;
        final Function callee;
        final Instruction site;
        final String argument;
        final long offset;
        Edge(Function caller, Function callee, Instruction site,
             String argument, long offset) {
            this.caller = caller;
            this.callee = callee;
            this.site = site;
            this.argument = argument;
            this.offset = offset;
        }
        String key() {
            return caller.getEntryPoint() + ">" + callee.getEntryPoint() +
                "@" + site.getAddress() + ":" + argument + ":" + offset;
        }
    }

    @Override
    public void run() throws Exception {
        String[] args = getScriptArgs();
        if (args.length < 1) {
            throw new IllegalArgumentException(
                "Usage: ExportVsmSequenceManagerOwnerFlow.java <output.md>");
        }
        File output = new File(args[0]);
        if (output.getParentFile() != null) output.getParentFile().mkdirs();

        ArrayDeque<State> queue = new ArrayDeque<>();
        Set<String> visited = new HashSet<>();
        LinkedHashMap<Address, Function> reached = new LinkedHashMap<>();
        LinkedHashMap<String, Edge> edges = new LinkedHashMap<>();
        List<Candidate> candidates = new ArrayList<>();
        LinkedHashMap<Integer, Function> managerMethods = new LinkedHashMap<>();

        Address vftable = toAddr(Long.toHexString(SEQUENCE_MANAGER_VFTABLE));
        for (int slot = 0; slot < SEQUENCE_MANAGER_VFTABLE_SLOTS; slot++) {
            monitor.checkCancelled();
            Address entry = vftable.add((long)slot * 8L);
            long pointer;
            try {
                pointer = currentProgram.getMemory().getLong(entry);
            } catch (Exception e) {
                continue;
            }
            if (pointer == 0L) continue;
            Function method = functionAt(pointer);
            if (method == null) continue;
            managerMethods.put(slot, method);
            Map<String, Long> initial = new LinkedHashMap<>();
            initial.put("RCX", 0L); // Windows x64 first argument: SequenceManager this.
            queue.addLast(new State(method, initial, 0));
        }

        Function loader = functionAt(0x18003b380L);
        if (loader != null) {
            Map<String, Long> initial = new LinkedHashMap<>();
            initial.put("RCX", 0L);
            queue.addLast(new State(loader, initial, 0));
        }

        while (!queue.isEmpty() && visited.size() < MAX_FUNCTION_STATES) {
            monitor.checkCancelled();
            State state = queue.removeFirst();
            if (!visited.add(state.key())) continue;
            Function function = state.function;
            reached.put(function.getEntryPoint(), function);

            Map<String, Long> pointers = new HashMap<>(state.ownerParameters);
            Map<String, Long> loadedSlots = new HashMap<>();

            InstructionIterator instructions =
                currentProgram.getListing().getInstructions(function.getBody(), true);
            while (instructions.hasNext()) {
                monitor.checkCancelled();
                Instruction instruction = instructions.next();
                String mnemonic = instruction.getMnemonicString().toUpperCase();

                if (instruction.getFlowType().isCall()) {
                    // Direct call [tracked object + displacement] or CALL reg
                    // where reg was loaded from a tracked S5API function slot.
                    Candidate candidate = directMemoryCandidate(function, instruction, pointers);
                    if (candidate != null) candidates.add(candidate);

                    String callReg = registerOnlyOperand(instruction, 0);
                    if (callReg != null) {
                        Long loaded = loadedSlots.get(callReg);
                        if (loaded != null && isTargetSlot(loaded.longValue())) {
                            candidates.add(new Candidate(function, instruction, loaded.longValue(),
                                "register-indirect after a tracked owner/table slot load",
                                callReg + " retains a value read through the SequenceManager owner"));
                        }
                    }

                    // Propagate only known owner-derived pointer arguments through
                    // direct calls. The callee's Windows x64 argument registers
                    // become its entry-state owner parameters.
                    Function callee = directCallee(instruction);
                    if (callee != null && state.depth < MAX_CALL_DEPTH) {
                        LinkedHashMap<String, Long> calleeParameters = new LinkedHashMap<>();
                        for (String argReg : ARG_REGISTERS) {
                            Long value = pointers.get(argReg);
                            if (value != null) {
                                calleeParameters.put(argReg, value);
                                Edge edge = new Edge(function, callee, instruction, argReg, value);
                                edges.put(edge.key(), edge);
                            }
                        }
                        if (!calleeParameters.isEmpty()) {
                            queue.addLast(new State(callee, calleeParameters, state.depth + 1));
                        }
                    }

                    // Windows x64 volatile integer registers are not retained
                    // across a call; callee-saved registers remain tracked.
                    clearVolatile(pointers);
                    clearVolatile(loadedSlots);
                    continue;
                }

                // These instructions do not overwrite operand 0. Keep
                // its tracked owner-pointer value intact.
                if ("CMP".equals(mnemonic) || "TEST".equals(mnemonic) ||
                    "PUSH".equals(mnemonic) || "NOP".equals(mnemonic) ||
                    "RET".equals(mnemonic) || mnemonic.startsWith("J")) {
                    continue;
                }

                String destination = destinationRegister(instruction);
                if (destination == null) continue;

                if ("LEA".equals(mnemonic)) {
                    pointers.remove(destination);
                    loadedSlots.remove(destination);
                    MemoryOperand memory = memoryOperand(instruction, 1);
                    if (memory != null) {
                        Long base = pointers.get(memory.base);
                        if (base != null) {
                            pointers.put(destination, base.longValue() + memory.displacement);
                        }
                    }
                    continue;
                }

                if ("MOV".equals(mnemonic) || "MOVABS".equals(mnemonic)) {
                    pointers.remove(destination);
                    loadedSlots.remove(destination);
                    String sourceReg = registerOnlyOperand(instruction, 1);
                    if (sourceReg != null) {
                        Long pointer = pointers.get(sourceReg);
                        if (pointer != null) pointers.put(destination, pointer);
                        Long loaded = loadedSlots.get(sourceReg);
                        if (loaded != null) loadedSlots.put(destination, loaded);
                    } else {
                        MemoryOperand memory = memoryOperand(instruction, 1);
                        if (memory != null) {
                            Long base = pointers.get(memory.base);
                            if (base != null) {
                                long absolute = base.longValue() + memory.displacement;
                                if (isTargetSlot(absolute)) {
                                    loadedSlots.put(destination, absolute);
                                }
                            }
                        }
                    }
                    continue;
                }

                if ("ADD".equals(mnemonic) || "SUB".equals(mnemonic)) {
                    Long current = pointers.get(destination);
                    Long immediate = immediateOperand(instruction, 1);
                    if (current != null && immediate != null) {
                        long delta = "ADD".equals(mnemonic)
                            ? immediate.longValue() : -immediate.longValue();
                        pointers.put(destination, current.longValue() + delta);
                    } else {
                        pointers.remove(destination);
                    }
                    loadedSlots.remove(destination);
                    continue;
                }

                pointers.remove(destination);
                loadedSlots.remove(destination);
            }
        }

        try (PrintWriter out = new PrintWriter(Files.newBufferedWriter(
                output.toPath(), StandardCharsets.UTF_8))) {
            out.println("# VSM SequenceManager owner-pointer flow");
            out.println();
            out.println("> Static Ghidra analysis only. No VSM or S5API native code is executed.");
            out.println();
            out.println("- Program: `" + currentProgram.getName() + "`");
            out.println("- Architecture: `" +
                currentProgram.getLanguage().getLanguageID().getIdAsString() + "`");
            out.println("- SequenceManager vftable: `" + vftable + "`");
            out.println("- Enumerated vftable slots: " + managerMethods.size() +
                " / " + SEQUENCE_MANAGER_VFTABLE_SLOTS);
            out.println("- Reached owner-carrying function states: " + visited.size());
            out.println("- Distinct reached functions: " + reached.size());
            out.println("- Direct-call owner argument edges: " + edges.size());
            out.println();

            out.println("## SequenceManager vtable methods");
            out.println();
            out.println("| Vtable slot | This offset | Function | Entry |");
            out.println("|---:|---:|---|---:|");
            for (Map.Entry<Integer, Function> method : managerMethods.entrySet()) {
                out.printf("| %d | +0x%x | `%s` | `%s` |%n",
                    method.getKey(), method.getKey() * 8,
                    method.getValue().getName(), method.getValue().getEntryPoint());
            }
            out.println();

            out.println("## Owner-derived direct-call edges");
            out.println();
            out.println("| Caller | Call site | Callee | Owner argument register | Pointer offset |");
            out.println("|---|---:|---|---|---:|");
            for (Edge edge : edges.values()) {
                out.printf("| `%s` | `%s` | `%s` | %s | +0x%x |%n",
                    edge.caller.getName(), edge.site.getAddress(),
                    edge.callee.getName(), edge.argument, edge.offset);
            }
            if (edges.isEmpty()) out.println("| - | - | no direct helper handoff retained owner provenance | - | - |");
            out.println();

            out.println("## Positively owner-derived calls to all 28 S5API export slots");
            out.println();
            out.println("| Export | Owner-relative slot | Caller | Entry | Call site | Form | Owner base |");
            out.println("|---|---:|---|---:|---:|---|---|");
            for (Candidate candidate : candidates) {
                out.printf("| `%s` | +0x%x | `%s` | `%s` | `%s` | %s | %s |%n",
                    exportNameForOwnerOffset(candidate.ownerOffset),
                    candidate.ownerOffset, candidate.caller.getName(),
                    candidate.caller.getEntryPoint(), candidate.instruction.getAddress(),
                    escape(candidate.form), escape(candidate.ownerBase));
            }
            if (candidates.isEmpty()) {
                out.println("| - | - | no owner-derived S5API export-slot call recovered | - | - | - | - |");
            }
            out.println();

            out.println("## Callsite instruction windows");
            out.println();
            for (int index = 0; index < candidates.size(); index++) {
                Candidate candidate = candidates.get(index);
                out.println("### " + (index + 1) + ". " + candidate.caller.getName() +
                    " at " + candidate.instruction.getAddress());
                out.println("- Candidate: " +
                    exportNameForOwnerOffset(candidate.ownerOffset));
                out.println("- Form: " + candidate.form);
                out.println("- Provenance: " + candidate.ownerBase);
                out.println("~~~asm");
                printWindow(out, candidate.caller, candidate.instruction);
                out.println("~~~");
                out.println();
            }

            out.println("## Reached functions");
            out.println();
            out.println("| Function | Entry | Body bytes |");
            out.println("|---|---:|---:|");
            for (Function function : reached.values()) {
                out.printf("| `%s` | `%s` | %d |%n",
                    function.getName(), function.getEntryPoint(),
                    function.getBody().getNumAddresses());
            }
            out.println();

            out.println("## Summary and coverage limits");
            out.println();
            out.println("- Owner pointer starts at RCX for each recovered SequenceManager vtable method.");
            out.println("- Direct calls propagate tracked owner-derived RCX/RDX/R8/R9 arguments to the callee.");
            out.println("- LEA, MOV, ADD and SUB register provenance is followed within each function.");
            out.println("- Windows x64 volatile registers are cleared after calls.");
            out.println("- Stack spills/reloads, indirect helper targets, arbitrary arithmetic, and hidden object-field pointer chains are not yet followed.");
            out.println("- A zero candidate count means no call to any of the 28 export slots was found in this bounded owner-provenance slice; it is not proof that no alternate dispatch path exists.");
        }
        println("SequenceManager owner-flow report written: " + output.getAbsolutePath());
    }

    private Function functionAt(long pointer) {
        Address address;
        try {
            address = toAddr(Long.toHexString(pointer));
        } catch (Exception e) {
            return null;
        }
        Function function = currentProgram.getFunctionManager().getFunctionAt(address);
        if (function == null) {
            function = currentProgram.getFunctionManager().getFunctionContaining(address);
        }
        return function;
    }

    private Function directCallee(Instruction instruction) {
        for (Reference reference : instruction.getReferencesFrom()) {
            if (!reference.getReferenceType().isCall()) continue;
            Function function = functionAt(reference.getToAddress().getOffset());
            if (function != null) return function;
        }
        return null;
    }

    private Candidate directMemoryCandidate(
            Function function, Instruction instruction, Map<String, Long> pointers) {
        for (int operand = 0; operand < instruction.getNumOperands(); operand++) {
            MemoryOperand memory = memoryOperand(instruction, operand);
            if (memory == null) continue;
            Long base = pointers.get(memory.base);
            if (base == null) continue;
            long absolute = base.longValue() + memory.displacement;
            if (isTargetSlot(absolute)) {
                return new Candidate(function, instruction, absolute,
                    "memory-indirect call using a SequenceManager-derived base",
                    memory.base + " = this + 0x" + Long.toHexString(base.longValue()));
            }
        }
        return null;
    }

    private String exportNameForOwnerOffset(long offset) {
        long delta = offset - 0x158L;
        if (delta < 0 || (delta & 7L) != 0) return "unknown S5API export";
        long slot = delta / 8L;
        if (slot < 0 || slot >= S5API_EXPORT_NAMES.length) {
            return "unknown S5API export";
        }
        return S5API_EXPORT_NAMES[(int)slot] + " (slot " + slot + ")";
    }

    private boolean isTargetSlot(long value) {
        long delta = value - 0x158L;
        return delta >= 0 && delta <= 27L * 8L && (delta & 7L) == 0;
    }

    private void clearVolatile(Map<String, Long> registers) {
        registers.remove("RAX");
        registers.remove("RCX");
        registers.remove("RDX");
        registers.remove("R8");
        registers.remove("R9");
        registers.remove("R10");
        registers.remove("R11");
    }

    private String destinationRegister(Instruction instruction) {
        if (instruction.getNumOperands() < 1) return null;
        String representation = instruction.getDefaultOperandRepresentation(0).trim();
        if (representation.indexOf('[') >= 0 || representation.indexOf(']') >= 0 ||
            representation.indexOf('+') >= 0 || representation.indexOf('*') >= 0 ||
            representation.indexOf(',') >= 0) return null;
        return canonicalRegisterFromOperand(instruction, 0);
    }

    private String registerOnlyOperand(Instruction instruction, int operand) {
        if (instruction.getNumOperands() <= operand) return null;
        String representation = instruction.getDefaultOperandRepresentation(operand).trim();
        if (representation.indexOf('[') >= 0 || representation.indexOf(']') >= 0 ||
            representation.indexOf('+') >= 0 || representation.indexOf('*') >= 0 ||
            representation.indexOf(',') >= 0) return null;
        return canonicalRegisterFromOperand(instruction, operand);
    }

    private String canonicalRegisterFromOperand(Instruction instruction, int operand) {
        for (Object object : instruction.getOpObjects(operand)) {
            if (object instanceof ghidra.program.model.lang.Register) {
                return canonicalRegister(
                    ((ghidra.program.model.lang.Register)object).getName());
            }
        }
        return null;
    }

    private String canonicalRegister(String register) {
        String value = register.toUpperCase();
        if ("EAX".equals(value) || "AX".equals(value) || "AL".equals(value) || "AH".equals(value)) return "RAX";
        if ("EBX".equals(value) || "BX".equals(value) || "BL".equals(value) || "BH".equals(value)) return "RBX";
        if ("ECX".equals(value) || "CX".equals(value) || "CL".equals(value) || "CH".equals(value)) return "RCX";
        if ("EDX".equals(value) || "DX".equals(value) || "DL".equals(value) || "DH".equals(value)) return "RDX";
        if ("ESI".equals(value) || "SI".equals(value)) return "RSI";
        if ("EDI".equals(value) || "DI".equals(value)) return "RDI";
        if ("EBP".equals(value) || "BP".equals(value)) return "RBP";
        if ("ESP".equals(value) || "SP".equals(value)) return "RSP";
        if (value.matches("R[0-9]+[DWB]")) return value.substring(0, value.length() - 1);
        return value;
    }

    private MemoryOperand memoryOperand(Instruction instruction, int operand) {
        if (instruction.getNumOperands() <= operand) return null;
        Object[] objects = instruction.getOpObjects(operand);
        String base = null;
        long displacement = 0L;
        int registerCount = 0;
        for (Object object : objects) {
            if (object instanceof ghidra.program.model.lang.Register) {
                registerCount++;
                base = canonicalRegister(
                    ((ghidra.program.model.lang.Register)object).getName());
            } else if (object instanceof ghidra.program.model.scalar.Scalar) {
                displacement = ((ghidra.program.model.scalar.Scalar)object).getSignedValue();
            }
        }
        if (registerCount != 1 || base == null) return null;
        String representation = instruction.getDefaultOperandRepresentation(operand);
        if (representation.indexOf('[') < 0 && representation.indexOf('(') < 0 &&
            !instruction.getMnemonicString().equalsIgnoreCase("LEA") &&
            !instruction.getMnemonicString().equalsIgnoreCase("CALL")) {
            return null;
        }
        return new MemoryOperand(base, displacement);
    }

    private Long immediateOperand(Instruction instruction, int operand) {
        if (instruction.getNumOperands() <= operand) return null;
        for (Object object : instruction.getOpObjects(operand)) {
            if (object instanceof ghidra.program.model.scalar.Scalar) {
                return Long.valueOf(((ghidra.program.model.scalar.Scalar)object).getSignedValue());
            }
        }
        return null;
    }

    private void printWindow(PrintWriter out, Function function, Instruction target) {
        InstructionIterator instructions =
            currentProgram.getListing().getInstructions(function.getBody(), true);
        ArrayDeque<Instruction> previous = new ArrayDeque<>();
        while (instructions.hasNext()) {
            Instruction instruction = instructions.next();
            if (instruction.getAddress().equals(target.getAddress())) {
                for (Instruction prior : previous) {
                    out.println(prior.getAddress() + "  " + prior.toString());
                }
                out.println(target.getAddress() + "  " + target.toString());
                return;
            }
            previous.addLast(instruction);
            while (previous.size() > WINDOW_BEFORE) previous.removeFirst();
        }
        out.println("Callsite not found in containing function body.");
    }

    private String escape(String value) {
        return value.replace("|", "\\|").replace("\n", " ");
    }
}
