// Focused static trace of VSM's temporary frame descriptor and ScoreElement collector.
// No VSM/S5API code is executed.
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

public class ExportVsmScoreElementCollector extends GhidraScript {
    private static final String[] SEEDS = {
        "18000dfe0", // collector request entry
        "18000eb20", // 16-byte item append
        "18000e370", // ScoreElement finalization
        "1800129c0", // ScoreElement construction/copy
        "180012700", // descriptor-group destruction
        "18000ef80", // descriptor-group deep copy
        "18000f050", // 16-byte group relocation
        "18000f200", // group sequence reset/destruction
        "18000ed00", // shared ScoreElement owner append
        "18000e080", // temporary descriptor wrapper
        "1800125b0", // 0x50-byte descriptor copy
        "180014940", // another 16-byte group producer
        "180014e30", // alternate ScoreElement construction path
        "180014bf0", // companion group construction path
        "180014500", // companion group construction path
        "180012da0", // score-file load -> ScoreElement creation
        "18000e470", // selected rendering-score list creation
        "18000e7f0", // score-file writer
        "18000e040", // group-sequence cleanup caller
        "18000ea90", // group-sequence cleanup caller
        "18000f0e0", // group-sequence relocation caller
        "180013d20", // score-file descriptor-list parser
        "180013590", // writes one 0x50 score descriptor to file
        "1800139d0", // score-file header parser
        "180013850", // file reader/writer helper
        "180014690", // retained score-list wrapper
        "180014750", // selected score-list wrapper
        "180012ae0", // constructs a range-sliced ScoreElement
        "18000ecc0", // shared ScoreElement release helper
        "180014d60"  // selected score-list range helper
    };

    @Override
    public void run() throws Exception {
        String[] args = getScriptArgs();
        if (args.length < 1) {
            throw new IllegalArgumentException(
                "Usage: ExportVsmScoreElementCollector.java <output.md>");
        }
        File output = new File(args[0]);
        if (output.getParentFile() != null) output.getParentFile().mkdirs();

        LinkedHashMap<Address, Function> functions = new LinkedHashMap<>();
        for (String seed : SEEDS) {
            monitor.checkCancelled();
            Address address = toAddr(seed);
            Function function = currentProgram.getFunctionManager().getFunctionAt(address);
            if (function == null) {
                function = currentProgram.getFunctionManager().getFunctionContaining(address);
            }
            if (function != null) functions.put(function.getEntryPoint(), function);
        }

        try (PrintWriter out = new PrintWriter(Files.newBufferedWriter(
                output.toPath(), StandardCharsets.UTF_8))) {
            out.println("# VSM region pitch collector and ScoreElement trace");
            out.println();
            out.println("> Static Ghidra analysis only. The supplied VSM.dll was not executed.");
            out.println();
            out.println("- Program: `" + currentProgram.getName() + "`");
            out.println("- Architecture: `" +
                currentProgram.getLanguage().getLanguageID().getIdAsString() + "`");
            out.println("- Image base: `" + currentProgram.getImageBase() + "`");
            out.println("- Resolved functions: " + functions.size() + " / " + SEEDS.length);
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
                    InstructionIterator iterator = currentProgram.getListing()
                        .getInstructions(function.getBody(), true);
                    int calls = 0;
                    while (iterator.hasNext()) {
                        monitor.checkCancelled();
                        Instruction instruction = iterator.next();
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
                            calls++;
                        }
                    }
                    if (calls == 0) out.println("| - | - | none recovered |");
                    out.println();
                }
            } finally {
                decompiler.dispose();
            }

            out.println("## Direct callers");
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
                    out.printf("| %s (`%s`) | %s | `%s` |%n",
                        target.getName(), target.getEntryPoint(),
                        caller == null ? "unknown" :
                            caller.getName() + " (" + caller.getEntryPoint() + ")",
                        reference.getFromAddress());
                }
            }
            out.println();
            out.println("## Interpretation limits");
            out.println();
            out.println("- Function names are internal labels, not UI parameter names.");
            out.println("- A 16-byte item is reported by storage stride only until its fields are mapped.");
            out.println("- Temporary descriptor ownership and ScoreElement output ownership are recorded separately.");
            out.println("- Static decompilation does not establish the full numeric interpolation formula.");
        }
        println("ScoreElement collector report written: " + output.getAbsolutePath());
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
