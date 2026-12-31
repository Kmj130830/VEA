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

/**
 * Focused static trace for the S5API real-spectrum FFT executor and its
 * staged complex kernels. This script does not execute any vendor code.
 */
public class ExportS5FftStageTrace extends GhidraScript {
    private static final String[] TARGETS = {
        "180040630", // real-spectrum FFT executor
        "180082a30", // complex-direction dispatcher / real-spectrum split
        "180082220", // native Float coefficient-table constructor
        "18004ec80", // FFT plan descriptor and coefficient-suffix setup
        "18007a000", // FFT size -> plan-table index
        "18007d700", // negative-direction complex core
        "18007fca0", // positive-direction complex core
        "18007cb90", // negative-direction input preparation
        "18007c1c0", // negative-direction output stage
        "18007f170", // positive-direction input preparation
        "18007b930", // positive-direction output stage
        "18007db00", // 16-Float stage
        "18007ddc0", // alternate 16-Float stage
        "18007e140", // 32-Float butterfly
        "18007e820", // 32-Float staged butterfly
        "1800803f0", // forward radix-eight prepass
        "180080940", // alternate radix-eight prepass
        "1800800c0", // 256-point inner staged plan
        "180081080"  // 1024-point outer staged plan
    };

    private static final String[] CALL_TARGETS = {
        "18007db00", "18007ddc0", "18007e140", "18007e820",
        "1800803f0", "180080940", "1800800c0",
        "180082220", "18004ec80"
    };

    private final LinkedHashMap<Address, Function> functions = new LinkedHashMap<>();

    @Override
    public void run() throws Exception {
        String[] args = getScriptArgs();
        if (args.length < 1) {
            throw new IllegalArgumentException(
                "Usage: ExportS5FftStageTrace.java <output.md>");
        }
        File output = new File(args[0]);
        if (output.getParentFile() != null) output.getParentFile().mkdirs();

        for (String hex : TARGETS) {
            Function function = functionAt(hex);
            if (function != null) functions.put(function.getEntryPoint(), function);
        }

        try (PrintWriter out = new PrintWriter(Files.newBufferedWriter(
                output.toPath(), StandardCharsets.UTF_8))) {
            out.println("# S5API FFT executor and staged-kernel trace");
            out.println();
            out.println("> Ghidra static decompilation only. No target code is executed.");
            out.println();
            out.println("- Program: " + currentProgram.getName());
            out.println("- Language: " + currentProgram.getLanguage().getLanguageID());
            out.println("- Image base: " + currentProgram.getImageBase());
            out.println();

            out.println("## Function inventory and direct call references");
            out.println();
            out.println("| RVA | Function | Body bytes | Prototype |");
            out.println("|---:|---|---:|---|");
            for (String hex : TARGETS) {
                monitor.checkCancelled();
                Function function = functionAt(hex);
                if (function == null) {
                    out.println("| 0x" + hex + " | not recovered | - | - |");
                    continue;
                }
                long rva = function.getEntryPoint().subtract(currentProgram.getImageBase());
                out.println("| 0x" + Long.toHexString(rva) + " | " +
                    function.getName() + " | " + function.getBody().getNumAddresses() +
                    " | " + prototype(function) + " |");
            }
            out.println();

            out.println("## Direct xrefs to FFT leaf and stage kernels");
            out.println();
            for (String hex : CALL_TARGETS) {
                Address targetAddress = toAddr(hex);
                Function target = functionAt(hex);
                out.println("### 0x" + hex +
                    (target == null ? " (not recovered)" : " " + target.getName()));
                out.println();
                ReferenceIterator references =
                    currentProgram.getReferenceManager().getReferencesTo(targetAddress);
                int count = 0;
                while (references.hasNext()) {
                    monitor.checkCancelled();
                    Reference reference = references.next();
                    Function caller = currentProgram.getFunctionManager()
                        .getFunctionContaining(reference.getFromAddress());
                    out.println("- " + (caller == null ? "<no containing function>" : caller.getName()) +
                        " at " + reference.getFromAddress() + " [" +
                        reference.getReferenceType() + "]");
                    count++;
                    if (caller != null && !functions.containsKey(caller.getEntryPoint())) {
                        functions.put(caller.getEntryPoint(), caller);
                    }
                }
                if (count == 0) out.println("- No direct references recovered.");
                out.println();
            }

            DecompInterface decompiler = new DecompInterface();
            decompiler.setOptions(new DecompileOptions());
            decompiler.openProgram(currentProgram);
            try {
                out.println("## Core executor and leaf-kernel decompilation");
                out.println();
                for (String hex : TARGETS) {
                    monitor.checkCancelled();
                    Function function = functionAt(hex);
                    if (function == null) continue;
                    emitDecompilation(out, decompiler, function);
                }

                out.println("## Decompilation of callers of FFT leaf/stage kernels");
                out.println();
                for (Map.Entry<Address, Function> item : functions.entrySet()) {
                    monitor.checkCancelled();
                    Function function = item.getValue();
                    boolean explicitlyTargeted = false;
                    for (String hex : TARGETS) {
                        Function target = functionAt(hex);
                        if (target != null && target.getEntryPoint().equals(function.getEntryPoint())) {
                            explicitlyTargeted = true;
                            break;
                        }
                    }
                    if (explicitlyTargeted) continue;
                    emitDecompilation(out, decompiler, function);
                }
            } finally {
                decompiler.dispose();
            }

            out.println("## Stage-call instruction windows");
            out.println();
            out.println("Windows show 18 instructions before and 5 after each selected CALL.");
            out.println("Register setup and coefficient/workspace pointer arithmetic remain visible.");
            out.println();
            String[] parentFunctions = {
                "1800800c0", "180081080", "180040630", "180082a30",
                "18004ec80", "180082220"
            };
            for (String parentHex : parentFunctions) {
                Function parent = functionAt(parentHex);
                if (parent == null) {
                    out.println("### 0x" + parentHex + " (not recovered)");
                    out.println();
                    continue;
                }
                out.println("### " + parent.getName() + " at " + parent.getEntryPoint());
                out.println();
                ArrayList<Instruction> instructions = instructionsOf(parent);
                for (int index = 0; index < instructions.size(); index++) {
                    monitor.checkCancelled();
                    Instruction instruction = instructions.get(index);
                    if (!"CALL".equalsIgnoreCase(instruction.getMnemonicString())) continue;
                    String target = directCallTarget(instruction);
                    if (target == null || !contains(CALL_TARGETS, target)) continue;
                    out.println("#### Call " + target + " at " + instruction.getAddress());
                    out.println();
                    printWindow(out, instructions, index, 18, 5);
                    out.println();
                }
            }
        }
        println("S5API FFT stage trace written: " + output.getAbsolutePath());
    }

    private void emitDecompilation(
        PrintWriter out, DecompInterface decompiler, Function function) {
        out.println("### " + function.getName() + " at " + function.getEntryPoint());
        out.println();
        out.println("- Prototype: " + prototype(function));
        out.println("- Body bytes: " + function.getBody().getNumAddresses());
        DecompileResults result = decompiler.decompileFunction(function, 60, monitor);
        if (result != null && result.decompileCompleted() &&
            result.getDecompiledFunction() != null) {
            out.println();
            out.println("```c");
            out.println(result.getDecompiledFunction().getC());
            out.println("```");
        } else {
            out.println("- Decompilation unavailable: " +
                (result == null ? "no result" : result.getErrorMessage()));
        }
        out.println();
    }

    private String directCallTarget(Instruction instruction) {
        for (int operand = 0; operand < instruction.getNumOperands(); operand++) {
            for (Object object : instruction.getOpObjects(operand)) {
                if (object instanceof Address) {
                    Address address = (Address)object;
                    return address.toString().toLowerCase().replace("0x", "");
                }
            }
        }
        return null;
    }

    private boolean contains(String[] values, String value) {
        for (String candidate : values) if (candidate.equalsIgnoreCase(value)) return true;
        return false;
    }

    private Function functionAt(String hex) {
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

    private void printWindow(
        PrintWriter out, ArrayList<Instruction> instructions,
        int center, int before, int after) {
        int begin = Math.max(0, center - before);
        int end = Math.min(instructions.size(), center + after + 1);
        out.println("| Address | Instruction |");
        out.println("|---:|---|");
        for (int index = begin; index < end; index++) {
            Instruction instruction = instructions.get(index);
            out.println("| " + instruction.getAddress() + " | `" +
                instruction.toString().replace("|", "\\|") + "` |");
        }
    }

    private String prototype(Function function) {
        StringBuilder result = new StringBuilder();
        result.append(function.getReturnType().getDisplayName()).append(" ")
            .append(function.getName()).append("(");
        ghidra.program.model.listing.Parameter[] parameters = function.getParameters();
        for (int index = 0; index < parameters.length; index++) {
            if (index > 0) result.append(", ");
            result.append(parameters[index].getDataType().getDisplayName())
                .append(" ").append(parameters[index].getName());
        }
        if (function.hasVarArgs()) {
            if (parameters.length > 0) result.append(", ");
            result.append("...");
        }
        return result.append(")").toString();
    }
}
