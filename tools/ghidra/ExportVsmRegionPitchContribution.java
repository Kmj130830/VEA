// Focused static trace of the VSM region frame pitch-contribution vector.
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

public class ExportVsmRegionPitchContribution extends GhidraScript {
    private static final String[] SEEDS = {
        "18009cd20", // per-frame pitch contribution vector producer
        "18009e3c0", // renderAsyncRegion parent and callsite
        "1800999f0", // final processing/commit helper called by producer
        "180099190", // section frame-count helper
        "18009e220", // timing/section preparation helper
        "1801454a0", // pitch/section event transformation helper
        "180099290", // event-relative time helper
        "180099320", // event-relative end helper
        "18008c040", // dynamic boundary-range append helper
        "18007b6b0", // frame-vector resize/fill helper
        "18007bca0", // frame-vector append helper
        "18007b4d0", // frame-vector extend helper
        "18007b170", // frame-vector transform helper
        "180069c30", // vector allocation/initialization helper
        "180036930", // typed vector append helper
        "180099010", // section interpolation scalar helper
        "180099870", // builds the per-frame output descriptor/value
        "18000e080", // appends the per-frame output descriptor/value
        "1800a2ff0", // appends Section/range interpolation state
        "18009fef0", // consumes the captured output collection in the region callback
        "1800a3550", // invokes the region callback closure
        "18000dfe0", // appends an owned 0x50-byte value to its destination collection
        "1800125b0", // copies the 0x50-byte per-frame value payload
        "18000eb20", // sink operation called by the custom output collector
        "18000e370", // finalizes the ScoreElement holder
        "18000ef80", // constructs/moves one 16-byte collector item
        "18000f050", // relocates 16-byte collector items
        "18000f200", // commits collector allocation pointers
        "18000ed00", // appends a shared ScoreElement to its owner
        "1800129c0", // builds ScoreElement from the item sequence
        "180012700", // destroys one collector item
        "1801451b0", // transforms event-parameter sequence used by pitch builder
        "180146fe0", // classifies adjacent frame-index boundaries
        "180149330", // finalizes the three-float output sequence
        "180099010", // interpolates scalar values from Section metadata
        "1801444a0", // exports ordered values from the internal boundary tree
        "180148a60", // appends a float to a growable float sequence
        "180148b40", // initializes a typed output structure
        "180148da0", // grows a float buffer
        "180148e60", // appends an output structure with an owned float array
        "1802bdb20"  // prepares/adjusts the Section boundary vector before tail-pop consumption
    };

    @Override
    public void run() throws Exception {
        String[] args = getScriptArgs();
        if (args.length < 1) {
            throw new IllegalArgumentException(
                "Usage: ExportVsmRegionPitchContribution.java <output.md>");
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
            out.println("# VSM region pitch-contribution vector trace");
            out.println();
            out.println("> Static Ghidra analysis of the supplied Windows AMD64 VSM.dll. No target code is executed.");
            out.println();
            out.println("- Program: `" + currentProgram.getName() + "`");
            out.println("- Architecture: `" +
                currentProgram.getLanguage().getLanguageID().getIdAsString() + "`");
            out.println("- Image base: `" + currentProgram.getImageBase() + "`");
            out.println("- Recovered seeded functions: " + functions.size() +
                " / " + SEEDS.length);
            out.println();

            DecompInterface decompiler = new DecompInterface();
            decompiler.setOptions(new DecompileOptions());
            decompiler.openProgram(currentProgram);
            try {
                out.println("## Seeded function decompilations");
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
                        function, 120, monitor);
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

            out.println("## Parent-to-producer callsite window");
            out.println();
            printCallWindows(out, "18009e3c0", "18009cd20", 28, 14);
            out.println();

            out.println("## Pitch-producer direct-call windows");
            out.println();
            printAllCallWindows(out, "18009cd20", 10, 6);
            out.println("## Expanded event-builder callsite argument setup");
            out.println();
            printCallWindows(out, "18009cd20", "1801454a0", 44, 18);
            out.println();
            out.println();

            out.println("## Section-interpolator call windows inside the event helper");
            out.println();
            printCallWindows(out, "1801454a0", "180099010", 28, 42);
            out.println();

            out.println("## Section boundary and fade transition instruction windows");
            out.println();
            printAddressWindow(out, "1801454a0", "180146a79", 18, 34);
            printAddressWindow(out, "1801454a0", "180146bc4", 18, 30);
            printAddressWindow(out, "1801454a0", "180146d0d", 18, 24);
            out.println();

            out.println("## Direct callers of each seeded helper");
            out.println();
            out.println("| Target | Caller | Call site |");
            out.println("|---|---|---:|");
            for (Map.Entry<Address, Function> entry : functions.entrySet()) {
                Function target = entry.getValue();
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

            out.println("## Scope cautions");
            out.println();
            out.println("- The report records observed prototypes, direct calls, and decompilations only.");
            out.println("- A helper name or a frame-vector write does not establish a user-facing pitch property name.");
            out.println("- The output passed through the function's first argument is not called F0 unless a consumer establishes that interpretation.");
            out.println("- Event, section, timing, and opaque object arguments remain separate until their identity and units are proven.");
            out.println();
        }
        println("VSM region pitch-contribution report written: " +
            output.getAbsolutePath());
    }

    private void printCallWindows(PrintWriter out, String callerSeed,
                                  String targetSeed, int before, int after) {
        Function caller = functionAt(callerSeed);
        Function target = functionAt(targetSeed);
        if (caller == null || target == null) {
            out.println("Caller or target could not be resolved.");
            return;
        }
        List<Instruction> instructions = instructions(caller);
        boolean found = false;
        for (int i = 0; i < instructions.size(); i++) {
            Instruction instruction = instructions.get(i);
            for (Reference reference : instruction.getReferencesFrom()) {
                if (!reference.getReferenceType().isCall() ||
                        !reference.getToAddress().equals(target.getEntryPoint())) continue;
                found = true;
                out.println("### " + caller.getName() + " -> " + target.getName() +
                    " at `" + instruction.getAddress() + "`");
                out.println();
                printWindow(out, instructions, i, before, after);
            }
        }
        if (!found) out.println("No direct call reference found for the requested pair.");
    }

    private void printAllCallWindows(PrintWriter out, String callerSeed,
                                     int before, int after) {
        Function caller = functionAt(callerSeed);
        if (caller == null) {
            out.println("Pitch producer function could not be resolved.");
            return;
        }
        List<Instruction> instructions = instructions(caller);
        for (int i = 0; i < instructions.size(); i++) {
            Instruction instruction = instructions.get(i);
            boolean hasCall = false;
            for (Reference reference : instruction.getReferencesFrom()) {
                if (reference.getReferenceType().isCall()) {
                    hasCall = true;
                    break;
                }
            }
            if (!hasCall) continue;
            out.println("### Call at `" + instruction.getAddress() + "`");
            out.println();
            printWindow(out, instructions, i, before, after);
        }
    }

    private void printAddressWindow(PrintWriter out, String functionSeed,
                                     String instructionAddress,
                                     int before, int after) {
        Function function = functionAt(functionSeed);
        if (function == null) {
            out.println("Function for address window could not be resolved.");
            return;
        }
        List<Instruction> functionInstructions = instructions(function);
        Address requested = toAddr(instructionAddress);
        for (int i = 0; i < functionInstructions.size(); i++) {
            if (functionInstructions.get(i).getAddress().equals(requested)) {
                out.println("### " + function.getName() + " around `" +
                    requested + "`");
                out.println();
                printWindow(out, functionInstructions, i, before, after);
                return;
            }
        }
        out.println("No instruction found at `" + requested + "`.");
        out.println();
    }

    private void printWindow(PrintWriter out, List<Instruction> instructions,
                             int center, int before, int after) {
        int begin = Math.max(0, center - before);
        int end = Math.min(instructions.size(), center + after + 1);
        out.println("```asm");
        for (int i = begin; i < end; i++) {
            Instruction current = instructions.get(i);
            out.println(current.getAddress() + "  " + current);
        }
        out.println("```");
        out.println();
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
}
