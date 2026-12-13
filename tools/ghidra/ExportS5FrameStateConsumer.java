// Focused static trace of the S5API block processor that consumes the
// 0x28-byte frame-state record created by VSM renderAsyncRegion.
// No S5API/VSM code is executed.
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
import ghidra.program.model.symbol.Symbol;
import ghidra.program.model.symbol.SymbolIterator;
import java.io.File;
import java.io.PrintWriter;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.regex.Pattern;

public class ExportS5FrameStateConsumer extends GhidraScript {
    private static final String EXPORT_NAME = "Func_92864e29";
    private static final Pattern FRAME_OFFSET = Pattern.compile(
        "(?i)(?:\\+\\s*0x0?(8|c|10|14|18|1c|20|24|28|2c)|\\[.*?\\+\\s*0x0?(8|c|10|14|18|1c|20|24|28|2c))"
    );

    @Override
    public void run() throws Exception {
        String[] args = getScriptArgs();
        if (args.length < 1) {
            throw new IllegalArgumentException(
                "Usage: ExportS5FrameStateConsumer.java <output.md>");
        }
        File output = new File(args[0]);
        if (output.getParentFile() != null) output.getParentFile().mkdirs();

        LinkedHashMap<Address, Function> targets = new LinkedHashMap<>();
        SymbolIterator symbols = currentProgram.getSymbolTable().getAllSymbols(true);
        int exportSymbolCount = 0;
        while (symbols.hasNext()) {
            monitor.checkCancelled();
            Symbol symbol = symbols.next();
            if (!EXPORT_NAME.equals(symbol.getName())) continue;
            exportSymbolCount++;
            Function function = currentProgram.getFunctionManager()
                .getFunctionAt(symbol.getAddress());
            if (function == null) {
                function = currentProgram.getFunctionManager()
                    .getFunctionContaining(symbol.getAddress());
            }
            if (function != null) targets.put(function.getEntryPoint(), function);
        }

        try (PrintWriter out = new PrintWriter(Files.newBufferedWriter(
                output.toPath(), StandardCharsets.UTF_8))) {
            out.println("# S5API frame-state consumer trace");
            out.println();
            out.println("> Static Ghidra analysis only. The supplied S5API.dll is not executed.");
            out.println();
            out.println("- Program: `" + currentProgram.getName() + "`");
            out.println("- Architecture: `" +
                currentProgram.getLanguage().getLanguageID().getIdAsString() + "`");
            out.println("- Image base: `" + currentProgram.getImageBase() + "`");
            out.println("- Exact export-name symbols: " + exportSymbolCount);
            out.println("- Recovered target functions: " + targets.size());
            out.println();

            if (targets.isEmpty()) {
                throw new IllegalStateException(
                    "Could not resolve the exact S5API export symbol " + EXPORT_NAME);
            }

            DecompInterface decompiler = new DecompInterface();
            decompiler.setOptions(new DecompileOptions());
            decompiler.openProgram(currentProgram);
            try {
                for (Map.Entry<Address, Function> entry : targets.entrySet()) {
                    monitor.checkCancelled();
                    Function function = entry.getValue();
                    out.println("## " + function.getName() + " at `" +
                        function.getEntryPoint() + "`");
                    out.println();
                    out.println("- Prototype: `" + function.getReturnType().getDisplayName() +
                        " " + function.getName() + "(" + parameters(function) + ")`");
                    out.println("- Body bytes: " + function.getBody().getNumAddresses());
                    out.println();

                    DecompileResults result = decompiler.decompileFunction(
                        function, 120, monitor);
                    if (result != null && result.decompileCompleted() &&
                            result.getDecompiledFunction() != null) {
                        out.println("### Decompilation");
                        out.println();
                        out.println("```c");
                        out.println(result.getDecompiledFunction().getC());
                        out.println("```");
                        out.println();
                    } else {
                        out.println("Decompilation unavailable: " +
                            (result == null ? "no result" : result.getErrorMessage()));
                        out.println();
                    }

                    out.println("### Instructions touching candidate frame offsets");
                    out.println();
                    out.println("The offset scan is intentionally syntactic. An offset is not assigned to the event pointer unless the decompilation/register provenance supports that base.");
                    out.println();
                    out.println("| Address | Instruction |");
                    out.println("|---:|---|");
                    InstructionIterator instructions = currentProgram.getListing()
                        .getInstructions(function.getBody(), true);
                    int matchCount = 0;
                    while (instructions.hasNext()) {
                        monitor.checkCancelled();
                        Instruction instruction = instructions.next();
                        String text = instruction.toString();
                        if (!FRAME_OFFSET.matcher(text).find()) continue;
                        matchCount++;
                        out.printf("| `%s` | `%s` |%n",
                            instruction.getAddress(), escapeCell(text));
                    }
                    if (matchCount == 0) {
                        out.println("| - | no candidate offset instructions matched |");
                    }
                    out.println();

                    out.println("### Direct callees and callsite windows");
                    out.println();
                    out.println("| Call site | Target | Recovered function |");
                    out.println("|---:|---:|---|");
                    instructions = currentProgram.getListing()
                        .getInstructions(function.getBody(), true);
                    LinkedHashMap<Address, Function> callees = new LinkedHashMap<>();
                    while (instructions.hasNext()) {
                        monitor.checkCancelled();
                        Instruction instruction = instructions.next();
                        for (Reference ref : instruction.getReferencesFrom()) {
                            if (!ref.getReferenceType().isCall()) continue;
                            Function callee = currentProgram.getFunctionManager()
                                .getFunctionAt(ref.getToAddress());
                            if (callee == null) {
                                callee = currentProgram.getFunctionManager()
                                    .getFunctionContaining(ref.getToAddress());
                            }
                            if (callee != null) callees.put(callee.getEntryPoint(), callee);
                            out.printf("| `%s` | `%s` | %s |%n",
                                instruction.getAddress(), ref.getToAddress(),
                                callee == null ? "unresolved/indirect" : callee.getName());
                        }
                    }
                    if (callees.isEmpty()) {
                        out.println("| - | - | no direct call target references recovered |");
                    }
                    out.println();

                    out.println("### Callers of the export");
                    out.println();
                    out.println("| Caller | Call site | Reference target |");
                    out.println("|---|---:|---:|");
                    ReferenceIterator callers = currentProgram.getReferenceManager()
                        .getReferencesTo(function.getEntryPoint());
                    int callerCount = 0;
                    while (callers.hasNext()) {
                        monitor.checkCancelled();
                        Reference ref = callers.next();
                        if (!ref.getReferenceType().isCall()) continue;
                        Function caller = currentProgram.getFunctionManager()
                            .getFunctionContaining(ref.getFromAddress());
                        callerCount++;
                        out.printf("| %s | `%s` | `%s` |%n",
                            caller == null ? "unknown" :
                                caller.getName() + " (" + caller.getEntryPoint() + ")",
                            ref.getFromAddress(), ref.getToAddress());
                    }
                    if (callerCount == 0) {
                        out.println("| no direct code references; VSM dispatches through its resolved function table | - | - |");
                    }
                    out.println();
                }
            } finally {
                decompiler.dispose();
            }
        }

        println("S5API frame-state consumer report written: " +
            output.getAbsolutePath());
    }

    private String parameters(Function function) {
        StringBuilder result = new StringBuilder();
        ghidra.program.model.listing.Parameter[] parameters =
            function.getParameters();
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

    private String escapeCell(String value) {
        return value.replace("|", "\\|");
    }
}
