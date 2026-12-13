// Focused static trace of the three-float result from FUN_1801454A0.
// No VSM or S5API code is executed.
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
import java.util.List;
import java.util.Map;

public class ExportVsmEventPitchTriple extends GhidraScript {
    private static final String[] SEEDS = {
        "1801454a0", // creates the 3-float event result
        "1801451b0", // transforms the parameter vector used by the builder
        "180146fe0", // classifies adjacent boundaries
        "180149330", // finalizes the three-float output sequence
        "180099010", // scalar interpolation helper
        "1801444a0", // exports ordered values from the internal boundary tree
        "180069c30", // typed frame-vector value initialization
        "1800221f0", // typed float-vector allocation
        "180022180", // typed float-vector destruction
        "180036930", // append/copy one float into a typed vector
        "180037f20", // vector storage commit/relocation
        "180148a60", // float-vector append used by curve construction
        "180148b40", // initializes a triple descriptor
        "180148da0", // grows an owned float buffer
        "180148e60"  // appends a descriptor with a float-array member
    };

    @Override
    public void run() throws Exception {
        String[] args = getScriptArgs();
        if (args.length < 1) {
            throw new IllegalArgumentException(
                "Usage: ExportVsmEventPitchTriple.java <output.md>");
        }
        File output = new File(args[0]);
        if (output.getParentFile() != null) output.getParentFile().mkdirs();

        LinkedHashMap<Address, Function> functions = new LinkedHashMap<>();
        for (String seed : SEEDS) {
            monitor.checkCancelled();
            Function function = functionAt(seed);
            if (function != null) functions.put(function.getEntryPoint(), function);
        }
        Function producer = functionAt("18009cd20");

        try (PrintWriter out = new PrintWriter(Files.newBufferedWriter(
                output.toPath(), StandardCharsets.UTF_8))) {
            out.println("# VSM event pitch triple helper trace");
            out.println();
            out.println("> Static Ghidra analysis of the supplied Windows AMD64 VSM.dll only. No target code is executed.");
            out.println();
            out.println("- Program: `" + currentProgram.getName() + "`");
            out.println("- Image base: `" + currentProgram.getImageBase() + "`");
            out.println("- Resolved helper functions: " + functions.size() + " / " + SEEDS.length);
            out.println();

            DecompInterface decompiler = new DecompInterface();
            decompiler.setOptions(new DecompileOptions());
            decompiler.openProgram(currentProgram);
            try {
                for (Map.Entry<Address, Function> entry : functions.entrySet()) {
                    monitor.checkCancelled();
                    Function function = entry.getValue();
                    out.println("## " + function.getName() + " at `" +
                        function.getEntryPoint() + "`");
                    out.println();
                    out.println("- Prototype: `" + function.getReturnType().getDisplayName() +
                        " " + function.getName() + "(" + parameters(function) + ")`");
                    out.println("- Body bytes: " + function.getBody().getNumAddresses());
                    DecompileResults result = decompiler.decompileFunction(
                        function, 90, monitor);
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
                    out.println("### Direct callees");
                    out.println();
                    out.println("| Call site | Target | Function |");
                    out.println("|---:|---:|---|");
                    int callCount = 0;
                    for (Instruction instruction : instructions(function)) {
                        for (Reference reference : instruction.getReferencesFrom()) {
                            if (!reference.getReferenceType().isCall()) continue;
                            Function callee = currentProgram.getFunctionManager()
                                .getFunctionAt(reference.getToAddress());
                            if (callee == null) {
                                callee = currentProgram.getFunctionManager()
                                    .getFunctionContaining(reference.getToAddress());
                            }
                            out.printf("| `%s` | `%s` | %s |%n",
                                instruction.getAddress(), reference.getToAddress(),
                                callee == null ? "unresolved/indirect" : callee.getName());
                            callCount++;
                        }
                    }
                    if (callCount == 0) out.println("| - | - | none recovered |");
                    out.println();
                }
            } finally {
                decompiler.dispose();
            }

            out.println("## FUN_18009CD20 call-site setup for FUN_1801454A0");
            out.println();
            out.println("The window is expanded before the call so Windows x64 stack arguments at caller RSP +0x20 through +0x40 can be reviewed together with register arguments.");
            out.println();
            if (producer == null) {
                out.println("FUN_18009CD20 could not be resolved.");
            } else {
                List<Instruction> all = instructions(producer);
                boolean found = false;
                for (int i = 0; i < all.size(); i++) {
                    Instruction instruction = all.get(i);
                    for (Reference reference : instruction.getReferencesFrom()) {
                        if (!reference.getReferenceType().isCall() ||
                                !reference.getToAddress().equals(toAddr("1801454a0"))) continue;
                        found = true;
                        out.println("### Call at `" + instruction.getAddress() + "`");
                        out.println();
                        printWindow(out, all, i, 42, 10);
                    }
                }
                if (!found) out.println("No direct call reference was recovered.");
            }

            out.println("## Direct callers of selected helpers");
            out.println();
            out.println("| Target | Caller | Call site |");
            out.println("|---|---|---:|");
            for (Map.Entry<Address, Function> entry : functions.entrySet()) {
                Function target = entry.getValue();
                ReferenceIterator references = currentProgram.getReferenceManager()
                    .getReferencesTo(target.getEntryPoint());
                while (references.hasNext()) {
                    monitor.checkCancelled();
                    Reference reference = references.next();
                    if (!reference.getReferenceType().isCall()) continue;
                    Function caller = currentProgram.getFunctionManager()
                        .getFunctionContaining(reference.getFromAddress());
                    out.printf("| %s | %s | `%s` |%n",
                        target.getName(),
                        caller == null ? "unknown" :
                            caller.getName() + " (" + caller.getEntryPoint() + ")",
                        reference.getFromAddress());
                }
            }
            out.println();
            out.println("## Interpretation limits");
            out.println();
            out.println("- The three 32-bit output lanes remain unnamed unless their direct dataflow establishes a narrow description.");
            out.println("- Event selector, modulation, section, and frame-override values are not automatically UI parameters.");
            out.println("- This report is static decompilation only; no vendor code was executed.");
        }
        println("Event pitch triple report written: " + output.getAbsolutePath());
    }

    private Function functionAt(String hex) {
        Address address = toAddr(hex);
        Function function = currentProgram.getFunctionManager().getFunctionAt(address);
        if (function == null) {
            function = currentProgram.getFunctionManager().getFunctionContaining(address);
        }
        return function;
    }

    private List<Instruction> instructions(Function function) {
        List<Instruction> result = new ArrayList<>();
        InstructionIterator iterator = currentProgram.getListing()
            .getInstructions(function.getBody(), true);
        while (iterator.hasNext()) result.add(iterator.next());
        return result;
    }

    private void printWindow(PrintWriter out, List<Instruction> instructions,
                             int center, int before, int after) {
        int begin = Math.max(0, center - before);
        int end = Math.min(instructions.size(), center + after + 1);
        out.println("```asm");
        for (int i = begin; i < end; i++) {
            Instruction instruction = instructions.get(i);
            out.println(instruction.getAddress() + "  " + instruction);
        }
        out.println("```");
        out.println();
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
