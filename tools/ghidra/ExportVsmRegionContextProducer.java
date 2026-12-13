// Focused static trace of VSM S5RendererContext construction and source arrays.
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
import ghidra.program.model.symbol.Symbol;
import ghidra.program.model.symbol.SymbolIterator;
import java.io.File;
import java.io.PrintWriter;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public class ExportVsmRegionContextProducer extends GhidraScript {
    private static final String[] SEEDS = {
        "180081310", // region worker
        "180082380", // region coordinator
        "18009e3c0", // renderAsyncRegion parent
        "18009cd20", // frame/range-array preparation helper
        "18000f580", // worker context preparation
        "18000f660", // alternate worker context preparation
        "180074d20", // region request descriptor
        "1801294d0", // render-context acquisition
        "180083f60", // conditional render-context/frame-array population
        "18009ae70", // builds local context source before the population call
        "180083db0", // copies the nested S5RendererParams subrecord
        "180083990", // destroys the temporary source object
        "18006a050", // copies the context member pointer-range structure
        "18009a100", // builds context +0x60 lane (property ID 0x10)
        "180085440", // builds context +0xA8 lane (property ID 0x11)
        "180085680", // builds context +0x90 lane (property ID 0x12)
        "180085b60", // builds context +0xD8 lane (property ID 0x13)
        "18009a660", // common property access/preparation helper
        "180084a80", // maps bounded property values to float-curve controls
        "180072cb0", // maps each source element through the selected curve
        "180099010", // interpolates Section curve values
        "180121450", // reads scalar settings selected by property ID
        "180084180", // initializes/copies an earlier context member
        "1800842b0"  // initializes S5RendererContext base state
    };

    private static final String[] CALL_TARGETS = {
        "180082380", "180082b80", "18009e3c0", "18009cd20",
        "18000f580", "18000f660", "180074d20", "1801294d0",
        "180083f60", "18009ae70", "180083db0", "180083990"
    };

    private static final int[] CONTEXT_OFFSETS = {
        0x30, 0x38, 0x60, 0x68, 0x78, 0x80, 0x90, 0x98,
        0xA8, 0xB0, 0xD8, 0xE0, 0x138, 0x140, 0x168, 0x170
    };

    @Override
    public void run() throws Exception {
        String[] args = getScriptArgs();
        if (args.length < 1) {
            throw new IllegalArgumentException(
                "Usage: ExportVsmRegionContextProducer.java <output.md>");
        }
        File output = new File(args[0]);
        if (output.getParentFile() != null) output.getParentFile().mkdirs();

        LinkedHashMap<Address, Function> functions = new LinkedHashMap<>();
        for (String seed : SEEDS) {
            Function function = functionAt(seed);
            if (function != null) functions.put(function.getEntryPoint(), function);
        }

        try (PrintWriter out = new PrintWriter(Files.newBufferedWriter(
                output.toPath(), StandardCharsets.UTF_8))) {
            out.println("# VSM S5RendererContext producer trace");
            out.println();
            out.println("> Static Ghidra analysis only. No supplied VSM/S5API code is executed.");
            out.println();
            out.println("- Program: `" + currentProgram.getName() + "`");
            out.println("- Architecture: `" +
                currentProgram.getLanguage().getLanguageID().getIdAsString() + "`");
            out.println("- Image base: `" + currentProgram.getImageBase() + "`");
            out.println();

            DecompInterface decompiler = new DecompInterface();
            decompiler.setOptions(new DecompileOptions());
            decompiler.openProgram(currentProgram);
            try {
                out.println("## Target function decompilations");
                out.println();
                for (Map.Entry<Address, Function> entry : functions.entrySet()) {
                    monitor.checkCancelled();
                    Function function = entry.getValue();
                    out.println("### " + function.getName() + " at `" +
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
                }
            } finally {
                decompiler.dispose();
            }

            out.println("## Direct call-site instruction windows");
            out.println();
            out.println("Each window is centered on a direct call instruction whose reference target matches a listed helper. Instructions are shown verbatim so stack argument setup and register provenance can be reviewed.");
            out.println();
            for (Map.Entry<Address, Function> entry : functions.entrySet()) {
                Function caller = entry.getValue();
                List<Instruction> instructions = instructions(caller);
                for (int i = 0; i < instructions.size(); i++) {
                    Instruction instruction = instructions.get(i);
                    for (Reference reference : instruction.getReferencesFrom()) {
                        if (!reference.getReferenceType().isCall()) continue;
                        String target = reference.getToAddress().toString().toLowerCase();
                        boolean selected = false;
                        for (String callTarget : CALL_TARGETS) {
                            if (target.endsWith(callTarget)) {
                                selected = true;
                                break;
                            }
                        }
                        if (!selected) continue;

                        out.println("### " + caller.getName() + " call at `" +
                            instruction.getAddress() + "` -> `" + target + "`");
                        out.println();
                        int begin = Math.max(0, i - 22);
                        int end = Math.min(instructions.size(), i + 12);
                        out.println("```asm");
                        for (int k = begin; k < end; k++) {
                            Instruction current = instructions.get(k);
                            out.println(current.getAddress() + "  " + current);
                        }
                        out.println("```");
                        out.println();
                    }
                }
            }

            out.println("## Candidate context-offset memory instructions");
            out.println();
            out.println("This is a syntactic scan within the selected producer/caller functions only. A displacement match is not itself proof of an S5RendererContext base.");
            out.println();
            out.println("| Function | Address | Instruction |");
            out.println("|---|---:|---|");
            for (Map.Entry<Address, Function> entry : functions.entrySet()) {
                Function function = entry.getValue();
                for (Instruction instruction : instructions(function)) {
                    monitor.checkCancelled();
                    String text = instruction.toString().toLowerCase();
                    for (int offset : CONTEXT_OFFSETS) {
                        String hex = Integer.toHexString(offset);
                        if (text.contains("+ 0x" + hex) ||
                                text.contains("+0x" + hex) ||
                                text.contains("+ 0x0" + hex) ||
                                text.contains("+0x0" + hex)) {
                            out.printf("| %s | `%s` | `%s` |%n",
                                function.getName(), instruction.getAddress(),
                                escapeCell(instruction.toString()));
                            break;
                        }
                    }
                }
            }
            out.println();

            out.println("## All direct callers of selected context helpers");
            out.println();
            out.println("| Target | Caller | Call site |");
            out.println("|---|---|---:|");
            for (String seed : SEEDS) {
                Function target = functionAt(seed);
                if (target == null) continue;
                ReferenceIterator refs = currentProgram.getReferenceManager()
                    .getReferencesTo(target.getEntryPoint());
                while (refs.hasNext()) {
                    monitor.checkCancelled();
                    Reference reference = refs.next();
                    if (!reference.getReferenceType().isCall()) continue;
                    Function caller = currentProgram.getFunctionManager()
                        .getFunctionContaining(reference.getFromAddress());
                    out.printf("| `%s` | %s | `%s` |%n",
                        target.getName(),
                        caller == null ? "unknown" :
                            "`" + caller.getName() + "` (" + caller.getEntryPoint() + ")",
                        reference.getFromAddress());
                }
            }
            out.println();
        }
        println("VSM region context producer report written: " +
            output.getAbsolutePath());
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

    private String escapeCell(String value) {
        return value.replace("|", "\\|");
    }
}
