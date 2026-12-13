// Focused static reconstruction of the S5Renderer::renderAsyncRegion
// frame-state record passed to the embedded S5API provider.
// No target code is executed.
import ghidra.app.decompiler.DecompInterface;
import ghidra.app.decompiler.DecompileOptions;
import ghidra.app.decompiler.DecompileResults;
import ghidra.app.script.GhidraScript;
import ghidra.program.model.address.Address;
import ghidra.program.model.listing.Function;
import ghidra.program.model.listing.Instruction;
import ghidra.program.model.listing.InstructionIterator;
import java.io.File;
import java.io.PrintWriter;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.regex.Pattern;

public class ExportVsmRegionFrameState extends GhidraScript {
    private static final String[] SEEDS = {
        "180081310", "180082380", "180082b80",
        "18009e3c0", "18009fef0", "1800a3550"
    };
    private static final Pattern FRAME_FIELD = Pattern.compile(
        "(?i)\\+\\s*0x0?(8|c|18|1c|20|24)(?:\\]|\\b)"
    );

    @Override
    public void run() throws Exception {
        String[] args = getScriptArgs();
        if (args.length < 1) {
            throw new IllegalArgumentException(
                "Usage: ExportVsmRegionFrameState.java <output.md>");
        }
        File output = new File(args[0]);
        if (output.getParentFile() != null) output.getParentFile().mkdirs();

        LinkedHashMap<Address, Function> functions = new LinkedHashMap<>();
        for (String seed : SEEDS) {
            Function f = functionAt(seed);
            if (f != null) functions.put(f.getEntryPoint(), f);
        }

        try (PrintWriter out = new PrintWriter(Files.newBufferedWriter(
                output.toPath(), StandardCharsets.UTF_8))) {
            out.println("# VSM region-render frame-state record trace");
            out.println();
            out.println("> Static Ghidra analysis of the supplied Windows AMD64 VSM.dll. No target code is executed.");
            out.println();
            out.println("- Program: `" + currentProgram.getName() + "`");
            out.println("- Image base: `" + currentProgram.getImageBase() + "`");
            out.println();

            DecompInterface decompiler = new DecompInterface();
            decompiler.setOptions(new DecompileOptions());
            decompiler.openProgram(currentProgram);
            try {
                for (Map.Entry<Address, Function> item : functions.entrySet()) {
                    monitor.checkCancelled();
                    Function f = item.getValue();
                    out.println("## " + f.getName() + " at `" + f.getEntryPoint() + "`");
                    out.println();
                    out.println("- Body bytes: " + f.getBody().getNumAddresses());
                    DecompileResults result = decompiler.decompileFunction(f, 90, monitor);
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
            } finally {
                decompiler.dispose();
            }

            Function callback = functionAt("18009fef0");
            out.println("## Callback instructions referencing candidate frame offsets");
            out.println();
            out.println("This is a raw operand scan of the callback body. Matching an offset alone does not establish a field's semantic name or base-object identity.");
            out.println();
            out.println("| Address | Instruction |");
            out.println("|---:|---|");
            if (callback != null) {
                InstructionIterator iterator =
                    currentProgram.getListing().getInstructions(callback.getBody(), true);
                while (iterator.hasNext()) {
                    monitor.checkCancelled();
                    Instruction instruction = iterator.next();
                    String text = instruction.toString();
                    if (FRAME_FIELD.matcher(text).find()) {
                        out.printf("| `%s` | `%s` |%n",
                            instruction.getAddress(), escapeCell(text));
                    }
                }
            } else {
                out.println("| - | callback function not recovered |");
            }
            out.println();
            out.println("## Call references to the region callback path");
            out.println();
            out.println("Function and thunk references are retained separately; this report does not merge the region-render callback with the exported partial-render callback.");
            out.println();
            out.println("| Target | Caller | Call site |");
            out.println("|---|---|---:|");
            for (String seed : SEEDS) {
                Address target = toAddr(seed);
                ghidra.program.model.symbol.ReferenceIterator refs =
                    currentProgram.getReferenceManager().getReferencesTo(target);
                while (refs.hasNext()) {
                    monitor.checkCancelled();
                    ghidra.program.model.symbol.Reference ref = refs.next();
                    if (!ref.getReferenceType().isCall()) continue;
                    Function caller = currentProgram.getFunctionManager()
                        .getFunctionContaining(ref.getFromAddress());
                    out.printf("| `%s` | %s | `%s` |%n",
                        target,
                        caller == null ? "-" : "`" + caller.getName() + "` (" + caller.getEntryPoint() + ")",
                        ref.getFromAddress());
                }
            }
        }
        println("VSM region frame-state report written: " + output.getAbsolutePath());
    }

    private Function functionAt(String hex) {
        Address address = toAddr(hex);
        Function f = currentProgram.getFunctionManager().getFunctionAt(address);
        if (f == null) f = currentProgram.getFunctionManager().getFunctionContaining(address);
        return f;
    }

    private String escapeCell(String value) {
        return value.replace("|", "\\|");
    }
}
