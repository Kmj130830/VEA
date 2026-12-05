// Focused static trace of VSM tick/time/frame conversion helpers.
// No native target code is executed.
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
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

public class ExportVsmTimebaseTrace extends GhidraScript {
    private static final String[][] TARGETS = {
        {"18005e9c0", "tick interval to elapsed-time conversion used by VSM render preparation"},
        {"18005ebc0", "inverse time/frame coordinate conversion candidate"}
    };

    @Override
    public void run() throws Exception {
        String[] args = getScriptArgs();
        if (args.length < 1) {
            throw new IllegalArgumentException("Usage: ExportVsmTimebaseTrace.java <output.md>");
        }
        File output = new File(args[0]);
        if (output.getParentFile() != null) output.getParentFile().mkdirs();

        Map<Address, Function> targets = new LinkedHashMap<>();
        Map<Address, String> labels = new LinkedHashMap<>();
        Map<Address, Function> callers = new LinkedHashMap<>();

        for (String[] target : TARGETS) {
            monitor.checkCancelled();
            Address address = toAddr(target[0]);
            Function function = currentProgram.getFunctionManager().getFunctionAt(address);
            if (function == null) {
                function = currentProgram.getFunctionManager().getFunctionContaining(address);
            }
            if (function == null) {
                println("No function found at " + address);
                continue;
            }
            targets.put(function.getEntryPoint(), function);
            labels.put(function.getEntryPoint(), target[1]);

            ReferenceIterator refs =
                currentProgram.getReferenceManager().getReferencesTo(function.getEntryPoint());
            int callRefs = 0;
            while (refs.hasNext()) {
                Reference ref = refs.next();
                if (!ref.getReferenceType().isCall()) continue;
                Function caller = currentProgram.getFunctionManager()
                    .getFunctionContaining(ref.getFromAddress());
                if (caller != null) {
                    callers.put(caller.getEntryPoint(), caller);
                    callRefs++;
                }
            }
            println(function.getName() + " callers: " + callRefs);
        }

        try (PrintWriter out = new PrintWriter(Files.newBufferedWriter(
                output.toPath(), StandardCharsets.UTF_8))) {
            out.println("# VSM tick/time/frame conversion trace");
            out.println();
            out.println("> Static Ghidra decompilation only. No VSM code was executed.");
            out.println();
            out.println("- Program: `" + currentProgram.getName() + "`");
            out.println("- Architecture: `" +
                currentProgram.getLanguage().getLanguageID().getIdAsString() + "`");
            out.println();

            out.println("## Relevant named symbols");
            out.println();
            out.println("| Symbol | Address | Type |");
            out.println("|---|---:|---|");
            SymbolIterator symbols = currentProgram.getSymbolTable().getAllSymbols(true);
            int symbolCount = 0;
            while (symbols.hasNext() && symbolCount < 400) {
                monitor.checkCancelled();
                Symbol symbol = symbols.next();
                String lower = symbol.getName().toLowerCase(Locale.ROOT);
                if (lower.contains("tempo") || lower.contains("timeaxis") ||
                    lower.contains("timebase") || lower.contains("tick")) {
                    out.printf("| `%s` | `%s` | %s |%n",
                        symbol.getName(), symbol.getAddress(), symbol.getSymbolType());
                    symbolCount++;
                }
            }
            if (symbolCount == 0) out.println("| - | no matching named symbols | - |");
            out.println();

            out.println("## Target function inventory");
            out.println();
            out.println("| Function | Address | Label | Prototype |");
            out.println("|---|---:|---|---|");
            for (Map.Entry<Address, Function> entry : targets.entrySet()) {
                Function f = entry.getValue();
                out.printf("| `%s` | `%s` | %s | `%s` |%n",
                    f.getName(), f.getEntryPoint(), labels.get(entry.getKey()),
                    prototype(f));
            }
            out.println();

            DecompInterface decompiler = new DecompInterface();
            decompiler.setOptions(new DecompileOptions());
            decompiler.openProgram(currentProgram);
            try {
                for (Map.Entry<Address, Function> entry : targets.entrySet()) {
                    emitFunction(out, decompiler, entry.getValue(),
                        "Target: " + labels.get(entry.getKey()));
                }

                out.println("## Direct caller inventory");
                out.println();
                out.println("The caller list is based on direct call references to the target entry points.");
                out.println();
                out.println("| Caller | Entry | Prototype |");
                out.println("|---|---:|---|");
                for (Function caller : callers.values()) {
                    out.printf("| `%s` | `%s` | `%s` |%n",
                        caller.getName(), caller.getEntryPoint(), prototype(caller));
                }
                out.println();

                for (Function caller : callers.values()) {
                    monitor.checkCancelled();
                    emitFunction(out, decompiler, caller, "Direct caller of a conversion helper");
                }
            } finally {
                decompiler.dispose();
            }

            out.println("## Interpretation guardrails");
            out.println();
            out.println("- A double return value is not automatically seconds; its producer and consumers must establish the scale.");
            out.println("- Tempo-map lookup, tick resolution, sample rate, and render-frame conversion are separate concepts until a concrete calculation connects them.");
            out.println("- Static decompilation does not prove runtime initialization values or callback behavior.");
        }
        println("VSM timebase trace written: " + output.getAbsolutePath());
    }

    private void emitFunction(PrintWriter out, DecompInterface decompiler,
                              Function function, String note) throws Exception {
        monitor.checkCancelled();
        out.println("## " + function.getName() + " at " + function.getEntryPoint());
        out.println();
        out.println("- Note: " + note);
        out.println("- Prototype: `" + prototype(function) + "`");
        out.println("- Body bytes: " + function.getBody().getNumAddresses());
        out.println();
        out.println("**Direct call targets**");
        out.println();
        InstructionIterator instructions = currentProgram.getListing()
            .getInstructions(function.getBody(), true);
        Map<Address, Function> callees = new LinkedHashMap<>();
        while (instructions.hasNext()) {
            Instruction instruction = instructions.next();
            ReferenceIterator refs = currentProgram.getReferenceManager()
                .getReferencesFrom(instruction.getAddress());
            while (refs.hasNext()) {
                Reference ref = refs.next();
                if (!ref.getReferenceType().isCall()) continue;
                Function callee = currentProgram.getFunctionManager()
                    .getFunctionContaining(ref.getToAddress());
                if (callee != null) callees.put(callee.getEntryPoint(), callee);
            }
        }
        if (callees.isEmpty()) {
            out.println("- No direct call targets recovered (indirect calls may still exist).");
        } else {
            for (Function callee : callees.values()) {
                out.println("- `" + callee.getName() + "` at `" +
                    callee.getEntryPoint() + "`");
            }
        }
        out.println();

        DecompileResults result = decompiler.decompileFunction(function, 90, monitor);
        if (result != null && result.decompileCompleted() &&
            result.getDecompiledFunction() != null) {
            out.println("~~~c");
            out.println(result.getDecompiledFunction().getC());
            out.println("~~~");
        } else {
            out.println("Decompilation unavailable: " +
                (result == null ? "no result" : result.getErrorMessage()));
        }
        out.println();
    }

    private String prototype(Function function) {
        StringBuilder builder = new StringBuilder(
            function.getReturnType().getDisplayName()).append(" ")
            .append(function.getName()).append("(");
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
}
