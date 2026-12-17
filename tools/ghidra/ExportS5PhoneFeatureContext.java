// Focused static trace of S5API phone-feature descriptor creation and inputs.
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
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.ArrayDeque;

public class ExportS5PhoneFeatureContext extends GhidraScript {
    private static final String[] SEEDS = {
        "18005a980", "1800591d0", "180050aa0", "180059c90", "180032750",
        "18006c720", "18003ab70", "18006fdb0", "180074a50",
        "18006c520", "180003a90", "180021c50",
        "18005b9a0", "18005c890", "18005cba0", "18004f2d0",
        "180012b40", "180013410", "180011680", "180013830",
        "180091610", "180097ff0", "180085d10", "180084040",
        "18004be40", "18004cb90", "18004d660",
        "18004ef60", "180047cb0", "180056d60", "180060270",
        "180056f40", "18005cba0", "18004f660", "18008e350",
        "180023760", "1800417d0", "18004e1e0", "18004e3b0",
        "18004c950", "18001acc0", "180083610", "180014f70"
    };
    private static final String[] TARGETS = {
        "180050aa0", "1800591d0", "18005a980", "180059c90", "18004f2d0",
        "180091610", "180097ff0", "180085d10",
        "180012b40", "180013410", "180011680", "180013830", "180032750",
        "18006c720", "18006fdb0", "180074a50", "18006c520", "180084040",
        "18004ef60", "180047cb0", "180056d60", "180060270",
        "180056f40", "18005cba0", "18004f660", "18008e350",
        "180023760", "1800417d0", "18004e1e0", "18004e3b0",
        "18004c950"
    };

    @Override
    public void run() throws Exception {
        String[] args = getScriptArgs();
        if (args.length < 1) throw new IllegalArgumentException(
            "Usage: ExportS5PhoneFeatureContext.java <output.md>");
        File output = new File(args[0]);
        if (output.getParentFile() != null) output.getParentFile().mkdirs();

        LinkedHashMap<Address, Function> functions = new LinkedHashMap<>();
        for (String hex : SEEDS) {
            monitor.checkCancelled();
            Function f = findFunctionAtAddress(hex);
            if (f != null) functions.put(f.getEntryPoint(), f);
        }

        try (PrintWriter out = new PrintWriter(Files.newBufferedWriter(
                output.toPath(), StandardCharsets.UTF_8))) {
            out.println("# S5API phone-feature descriptor and render-context trace");
            out.println();
            out.println("> Static Ghidra analysis only. S5API.dll is not executed.");
            out.println();
            out.println("- Program: " + currentProgram.getName());
            out.println("- Architecture: " + currentProgram.getLanguage().getLanguageID().getIdAsString());
            out.println("- Image base: " + currentProgram.getImageBase());
            out.println();

            out.println("## Seed functions");
            out.println();
            out.println("| Address | Function | Body bytes |");
            out.println("|---:|---|---:|");
            for (String hex : SEEDS) {
                Address address = toAddr(hex);
                Function f = findFunctionAtAddress(hex);
                if (f == null) out.printf("| %s | not recovered | - |%n", address);
                else out.printf("| %s | %s | %d |%n",
                    address, f.getName(), f.getBody().getNumAddresses());
            }
            out.println();

            out.println("## Callsite cross-references and preceding instructions");
            out.println();
            for (String hex : TARGETS) {
                monitor.checkCancelled();
                Address target = toAddr(hex);
                Function targetFunction = findFunctionAtAddress(hex);
                out.println("### Target " + target + " (" +
                    (targetFunction == null ? "not recovered" : targetFunction.getName()) + ")");
                out.println();
                ReferenceIterator refs = currentProgram.getReferenceManager().getReferencesTo(target);
                int count = 0;
                while (refs.hasNext()) {
                    Reference ref = refs.next();
                    if (!ref.getReferenceType().isCall()) continue;
                    Function caller = currentProgram.getFunctionManager()
                        .getFunctionContaining(ref.getFromAddress());
                    if (caller == null) continue;
                    count++;
                    out.println("#### Caller " + caller.getName() + " at " +
                        caller.getEntryPoint() + ", call " + ref.getFromAddress());
                    out.println();
                    out.println("~~~asm");
                    printPrecedingInstructions(out, caller, ref.getFromAddress(), 72);
                    out.println("~~~");
                    out.println();
                }
                if (count == 0) {
                    out.println("- No direct call reference recovered.");
                    out.println();
                }
            }

            out.println("## Raw constructor and category-map instruction bodies");
            out.println();
            out.println("> Full instruction bodies are included for the active-context initialization chain. Register bases are retained so a matching field displacement is not mistaken for a field in another object.");
            out.println();
            String[] constructorTraceTargets = {
                "1800591d0", // caller preparing the active phone render context
                "180050aa0", // nested active-context initializer
                "18005a980", // adjacent phone/context subobject constructor
                "180059c90", // adjacent phone/context subobject constructor
                "18004f2d0", // render-context setup helper
                "18004ef60", // aligned workspace geometry and float-buffer initializer (not a category tree)
                "180047cb0", // category-map maximum-index query helper
                "18005cba0", // model-context workspace subobject initializer
                "180056d60", // phone descriptor writer used by the VSM context owner
                "180060270", // nested phone-descriptor subobject constructor
                "180056f40", // nested typed model-property helper
                "18004f660", // phone descriptor/feature-context owner helper
                "18008e350", // Func_5fd62874 phone descriptor owner
                "180023760", // selects the model subobject used to populate local_198
                "1800417d0", // packages the selected model object for the render context
                "18004e1e0", // derives native context selector byte
                "18004e3b0", // derives native alternate/context selector byte
                "18004c950", // prepares adjacent context-owned category/config data
                "18006c520", // generic static phone-group map construction
                "180074a50"  // active context label/category lookup
            };
            for (String hex : constructorTraceTargets) {
                monitor.checkCancelled();
                Function function = findFunctionAtAddress(hex);
                out.println("### Instructions at 0x" + hex +
                    (function == null ? " (not recovered)" : " — " + function.getName()));
                out.println();
                if (function == null) {
                    out.println("- Function not recovered.");
                    out.println();
                    continue;
                }
                out.println("- Entry: " + function.getEntryPoint());
                out.println("- Body bytes: " + function.getBody().getNumAddresses());
                out.println("~~~asm");
                InstructionIterator iterator =
                    currentProgram.getListing().getInstructions(function.getBody(), true);
                int instructionCount = 0;
                while (iterator.hasNext() && instructionCount < 360) {
                    monitor.checkCancelled();
                    Instruction instruction = iterator.next();
                    out.println(instruction.getAddress() + "  " + instruction);
                    instructionCount++;
                }
                if (iterator.hasNext()) {
                    out.println("... instruction body truncated after 360 instructions ...");
                }
                out.println("~~~");
                out.println();
            }

            out.println("## Exact strings in FUN_180074a50 pointer tables");
            out.println();
            out.println("These are read-only pointer tables referenced before the filtered-label fallback. Their contents determine whether a spelling reaches descriptor-tree lookup or the short-label return gate.");
            out.println();
            writePointerStringTable(out, "1801c3080", "1801c3238",
                "PTR_DAT_1801c3080 to 0x1801c3238");
            writePointerStringTable(out, "1801c3240", "1801c3328",
                "PTR_DAT_1801c3240 to 0x1801c3328");
            out.println();

            out.println("## Descriptor-field reference scan");
            out.println();
            out.println("Operand-0 references to the phone descriptor fields are listed below. " +
                "Both the Func_417eec3e context (+0xD0) and the Func_133d38ab context (+0x288) are scanned.");
            out.println();
            out.println("| Field offset | Function | Instruction address | Operand 0 / instruction |");
            out.println("|---:|---|---:|---|");
            String[] descriptorFieldOffsets = {
                "0xe0", "0xe4", "0xe8", "0xec", "0xf0", "0xf4", "0xf5", "0xf6",
                "0x298", "0x29c", "0x2a0", "0x2a4", "0x2a8", "0x2ac", "0x2ad", "0x2ae"
            };
            LinkedHashMap<Address, Function> fieldReferenceFunctions = new LinkedHashMap<>();
            int fieldReferenceCount = 0;
            InstructionIterator allInstructions = currentProgram.getListing().getInstructions(true);
            while (allInstructions.hasNext()) {
                monitor.checkCancelled();
                Instruction instruction = allInstructions.next();
                if (instruction.getNumOperands() < 1) continue;
                String operand0 = instruction.getDefaultOperandRepresentation(0);
                String lower = operand0.toLowerCase();
                if (!lower.contains("[")) continue;
                for (String offset : descriptorFieldOffsets) {
                    if (lower.contains("+ " + offset + "]") ||
                        lower.contains("+ " + offset + " ") ||
                        lower.endsWith("+ " + offset)) {
                        Function owner = currentProgram.getFunctionManager()
                            .getFunctionContaining(instruction.getAddress());
                        String ownerName = owner == null ? "data/non-function" :
                            owner.getName() + " at " + owner.getEntryPoint();
                        out.printf("| %s | %s | %s | %s |%n",
                            offset, ownerName, instruction.getAddress(), instruction.toString());
                        fieldReferenceCount++;
                        if (owner != null && fieldReferenceFunctions.size() < 120) {
                            fieldReferenceFunctions.put(owner.getEntryPoint(), owner);
                        }
                    }
                }
            }
            if (fieldReferenceCount == 0) {
                out.println("| - | no direct operand-0 field references recovered | - |");
            }
            out.println();
            out.println("Functions with descriptor-offset references: " +
                fieldReferenceFunctions.size() + ".");
            out.println();

            out.println("## Decompilation");
            out.println();
            DecompInterface decompiler = new DecompInterface();
            decompiler.setOptions(new DecompileOptions());
            decompiler.openProgram(currentProgram);
            try {
                int index = 0;
                for (Map.Entry<Address, Function> item : functions.entrySet()) {
                    monitor.checkCancelled();
                    Function f = item.getValue();
                    index++;
                    out.println("### " + index + ". " + f.getName() + " at " + f.getEntryPoint());
                    out.println();
                    out.println("- Body bytes: " + f.getBody().getNumAddresses());
                    DecompileResults result = decompiler.decompileFunction(f, 30, monitor);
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
        println("S5API phone-feature context report written: " + output.getAbsolutePath());
    }

    private void writePointerStringTable(
        PrintWriter out,
        String startHex,
        String endHex,
        String label
    ) throws Exception {
        Address cursor = toAddr(startHex);
        Address end = toAddr(endHex);
        out.println("### " + label);
        out.println();
        out.println("| Slot | Pointer | Exact C string |");
        out.println("|---:|---:|---|");
        int count = 0;
        while (cursor.compareTo(end) < 0) {
            monitor.checkCancelled();
            long pointer = currentProgram.getMemory().getLong(cursor);
            String value = pointer == 0L ? "<null>" : readAsciiCString(toAddr(pointer), 256);
            out.printf("| %s | 0x%x | %s |%n",
                cursor, pointer, escapeMarkdown(value));
            count++;
            cursor = cursor.add(8);
        }
        out.println();
        out.println("- Pointer count: " + count);
        out.println();
    }

    private String readAsciiCString(Address address, int maximumBytes) throws Exception {
        StringBuilder value = new StringBuilder();
        for (int i = 0; i < maximumBytes; i++) {
            monitor.checkCancelled();
            int next = currentProgram.getMemory().getByte(address.add(i)) & 0xff;
            if (next == 0) return value.toString();
            if (next >= 0x20 && next <= 0x7e) value.append((char) next);
            else value.append(String.format("\\x%02x", next));
        }
        return value.append("...").toString();
    }

    private String escapeMarkdown(String value) {
        return value.replace("\\", "\\\\").replace("|", "\\|");
    }

    private Function findFunctionAtAddress(String hex) {
        Address address = toAddr(hex);
        Function f = currentProgram.getFunctionManager().getFunctionAt(address);
        if (f == null) f = currentProgram.getFunctionManager().getFunctionContaining(address);
        return f;
    }

    private void printPrecedingInstructions(
        PrintWriter out, Function function, Address callAddress, int window) {
        InstructionIterator iterator =
            currentProgram.getListing().getInstructions(function.getBody(), true);
        ArrayDeque<Instruction> prior = new ArrayDeque<>();
        Instruction callInstruction = null;
        while (iterator.hasNext()) {
            Instruction instruction = iterator.next();
            if (instruction.getAddress().equals(callAddress)) {
                callInstruction = instruction;
                break;
            }
            prior.addLast(instruction);
            while (prior.size() > window) prior.removeFirst();
        }
        for (Instruction instruction : prior) {
            out.println(instruction.getAddress() + "  " + instruction);
        }
        if (callInstruction != null) {
            out.println(callInstruction.getAddress() + "  " + callInstruction);
        } else {
            out.println("Callsite instruction not present in caller body.");
        }
    }
}
