// Focused static analysis of the VSM Note phoneme-position storage helpers.
// No native code is executed. The report is limited to raw field/array and
// index handling observed in the supplied Windows AMD64 VSM.dll.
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

public class ExportVsmNotePositionCore extends GhidraScript {
    private static final String[][] TARGETS = {
        {"180135590", "effective position view with indexed overrides"},
        {"1801356b0", "effective position indexed read"},
        {"1801357c0", "maximum override index plus one"},
        {"180135b60", "edited phoneme-position mutation"},
        {"180135e60", "position override validation and tree mutation"},
        {"1801361f0", "acceptable phoneme-position range helper"},
        {"180136490", "previous/leading neighboring-note context"},
        {"180136620", "next/trailing neighboring-note context"},
        {"180036930", "append value to effective position vector"},
        {"18013c530", "phoneme-position editability check"},
        {"180022180", "temporary vector-view cleanup"}
    };

    @Override
    public void run() throws Exception {
        String[] args = getScriptArgs();
        if (args.length < 1) {
            throw new IllegalArgumentException(
                "Usage: ExportVsmNotePositionCore.java <output.md>");
        }
        File output = new File(args[0]);
        if (output.getParentFile() != null) output.getParentFile().mkdirs();

        Map<Address, Function> functions = new LinkedHashMap<>();
        Map<Address, String> labels = new LinkedHashMap<>();
        for (String[] target : TARGETS) {
            monitor.checkCancelled();
            Address address = toAddr(target[0]);
            Function function = currentProgram.getFunctionManager().getFunctionAt(address);
            if (function == null) {
                function = currentProgram.getFunctionManager().getFunctionContaining(address);
            }
            if (function != null) {
                functions.put(function.getEntryPoint(), function);
                labels.put(function.getEntryPoint(), target[1]);
            }
        }

        try (PrintWriter out = new PrintWriter(Files.newBufferedWriter(
                output.toPath(), StandardCharsets.UTF_8))) {
            out.println("# VSM Note phoneme-position core helpers");
            out.println();
            out.println("> Static Ghidra analysis only. No VSM or G2PA code was executed.");
            out.println();
            out.println("- Program: `" + currentProgram.getName() + "`");
            out.println("- Architecture: `" +
                currentProgram.getLanguage().getLanguageID().getIdAsString() + "`");
            out.println();
            out.println("## Helper inventory");
            out.println();
            out.println("| Function | Address | Label | Body bytes | Prototype |");
            out.println("|---|---:|---|---:|---|");
            for (Map.Entry<Address, Function> entry : functions.entrySet()) {
                Function function = entry.getValue();
                out.printf("| `%s` | `%s` | %s | %d | `%s` |%n",
                    function.getName(), function.getEntryPoint(),
                    labels.get(entry.getKey()), function.getBody().getNumAddresses(),
                    prototype(function));
            }
            out.println();

            DecompInterface decompiler = new DecompInterface();
            decompiler.setOptions(new DecompileOptions());
            decompiler.openProgram(currentProgram);
            try {
                for (Map.Entry<Address, Function> entry : functions.entrySet()) {
                    monitor.checkCancelled();
                    Function function = entry.getValue();
                    out.println("## " + function.getName() + " at " + function.getEntryPoint());
                    out.println();
                    out.println("- Label: " + labels.get(entry.getKey()));
                    out.println("- Prototype: `" + prototype(function) + "`");
                    out.println("- Body bytes: " + function.getBody().getNumAddresses());
                    out.println();
                    out.println("**Direct call xrefs**");
                    out.println();
                    ReferenceIterator references =
                        currentProgram.getReferenceManager().getReferencesTo(function.getEntryPoint());
                    int count = 0;
                    while (references.hasNext() && count < 120) {
                        Reference reference = references.next();
                        if (!reference.getReferenceType().isCall()) continue;
                        Function caller = currentProgram.getFunctionManager()
                            .getFunctionContaining(reference.getFromAddress());
                        out.println("- " + reference.getFromAddress() + " in " +
                            (caller == null ? "<unknown>" :
                                caller.getName() + " at " + caller.getEntryPoint()));
                        count++;
                    }
                    if (count == 0) out.println("- No direct call xrefs recovered.");
                    DecompileResults result =
                        decompiler.decompileFunction(function, 60, monitor);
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

            out.println("## Interpretation guardrails");
            out.println();
            out.println("- Integer width and memory offsets do not establish units such as ticks, milliseconds, samples, or normalized note fractions.");
            out.println("- A helper's arguments and return value must be followed to its callers and consumers before naming a semantic unit.");
            out.println("- The original-position array and edited-position view must remain separate unless a verified mutation path proves their relationship.");
        }
        println("VSM Note phoneme-position core report written: " + output.getAbsolutePath());
    }

    private String prototype(Function function) {
        StringBuilder builder = new StringBuilder(function.getReturnType().getDisplayName())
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
}
