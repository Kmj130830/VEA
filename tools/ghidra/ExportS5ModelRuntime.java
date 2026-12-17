import ghidra.app.decompiler.DecompInterface;
import ghidra.app.decompiler.DecompileOptions;
import ghidra.app.decompiler.DecompileResults;
import ghidra.app.script.GhidraScript;
import ghidra.program.model.address.Address;
import ghidra.program.model.listing.Function;
import ghidra.program.model.listing.Instruction;
import ghidra.program.model.listing.InstructionIterator;
import ghidra.program.model.symbol.Reference;
import java.io.File;
import java.io.PrintWriter;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.Map;

public class ExportS5ModelRuntime extends GhidraScript {
    private static final int MAX_FUNCTIONS = 180;
    private static final int MAX_DEPTH = 1;

    private static final class Work {
        final Function function;
        final int depth;
        Work(Function f, int d) { function = f; depth = d; }
    }

    @Override
    public void run() throws Exception {
        String[] args = getScriptArgs();
        if (args.length < 1) throw new IllegalArgumentException("Usage: ExportS5ModelRuntime.java <output.md>");
        File output = new File(args[0]);
        if (output.getParentFile() != null) output.getParentFile().mkdirs();

        String[] seeds = {
            "180068190", "180020190", "1800214c0", "18005ebe0",
            "18005fd62874", "18006fdb0", "180024a90", "180064670",
            "180047900", "1800c7ad0", "1800c1a30", "1800ccdb0",
            // Both reverse-transition operators selected by render-state +0x59.
            "1800c6390", "1800c72d0",
            "1800c5260", "1800c3740", "1800c1060", "1800c1210",
            "1800df720", "1800c0ee0", "18012d350", "18012e0d0",
            "180130b70", "18012d460", "18012f280", "180130ce0",
            // Caller of the shared VTMG graph loader (FUN_180068190).
            "18008d5b2",
            // Adjacent 0x2e8-byte model-context builder with a separate typed-JSON path.
            "18008d650",
            // Post-residual output-head and model-to-spectrum boundary.
            "1800c3930", "1800d52b0", "1800d5610",
            "1800cea30", "1800ceba0", "1800c7920",
            "1800c3740", "18012c740",
            // The Boolean model property written to render-context +0x59 selects
            // standard Banked (+0) versus Alternate (+nonzero) transitions.
            "1800e6de0", "1800dc260", "1800c0960", "1800b6d40",
            // Model-option key getters for output representation and carrier-fuse selectors.
            "1800e6c20", "1800dfb50",
            // Optional carrier-fusion Dense weight and bias key getters.
            "1800e9580", "1800e9740",
            // Carrier Dense descriptor shape and generic model tensor attachment helpers.
            "1800bbf10", "1800c06c0", "1800d5970", "1800d4610",
            "1800beaa0",
            // Both interpolation implementations behind the post-residual wrapper.
            "1800c4080", "1800c39f0", "1800dc2e0",
            // Carrier fallback normalizer and second output-head tensor keys.
            "1800e9900", "1800e9ac0", "1800e9c80", "1800e9e40",
            // Carrier input transforms, feature copy and GEMM helpers.
            "1800c7920", "1800c5260", "1800c3740", "1800df720",
            "1800dc260", "1800c0960",
            // Related keys guarding multi-part model interpolation data.
            "1800e0250", "1800e2cb0", "1800e2930", "1800e2af0",
            "1800e2770", "1800dfed0"
        };

        LinkedHashMap<Address, Function> selected = new LinkedHashMap<>();
        LinkedHashMap<Address, Integer> depths = new LinkedHashMap<>();
        try (PrintWriter out = new PrintWriter(Files.newBufferedWriter(output.toPath(), StandardCharsets.UTF_8))) {
            out.println("# S5API model runtime and DSP operator trace");
            out.println();
            out.println("> Static reverse engineering only; all native code is analyzed offline and never executed.");
            out.println();
            out.println("- Program: " + currentProgram.getName());
            out.println("- Architecture: " + currentProgram.getLanguage().getLanguageID().getIdAsString());
            out.println("- Image base: " + currentProgram.getImageBase());
            out.println();
            out.println("## Seed functions and direct callers");
            out.println();

            for (String hex : seeds) {
                monitor.checkCancelled();
                Address address = toAddr(hex);
                Function f = currentProgram.getFunctionManager().getFunctionAt(address);
                if (f == null) f = currentProgram.getFunctionManager().getFunctionContaining(address);
                if (f == null) {
                    out.println("- " + hex + ": function not recovered");
                    continue;
                }
                if (!selected.containsKey(f.getEntryPoint())) {
                    selected.put(f.getEntryPoint(), f);
                    depths.put(f.getEntryPoint(), 0);
                }
                out.println("- " + hex + " -> " + f.getName() + " at " + f.getEntryPoint() +
                    " (body bytes " + f.getBody().getNumAddresses() + ")");
            }
            out.println();

            out.println("## References to selected entry points");
            out.println();
            for (Map.Entry<Address, Function> item : selected.entrySet()) {
                monitor.checkCancelled();
                out.println("### " + item.getValue().getName() + " at " + item.getKey());
                int count = 0;
                for (Reference ref : currentProgram.getReferenceManager().getReferencesTo(item.getKey())) {
                    Function caller = currentProgram.getFunctionManager().getFunctionContaining(ref.getFromAddress());
                    if (caller != null) {
                        out.println("- " + caller.getName() + " call/reference at " + ref.getFromAddress());
                        count++;
                    }
                }
                if (count == 0) out.println("- No direct code references recovered.");
                out.println();
            }

            // Include one layer of direct callees for tensor loaders and DSP operators.
            for (Map.Entry<Address, Function> item : new LinkedHashMap<>(selected).entrySet()) {
                monitor.checkCancelled();
                if (selected.size() >= MAX_FUNCTIONS) break;
                InstructionIterator it = currentProgram.getListing().getInstructions(item.getValue().getBody(), true);
                while (it.hasNext() && selected.size() < MAX_FUNCTIONS) {
                    Instruction ins = it.next();
                    for (Reference ref : ins.getReferencesFrom()) {
                        if (!ref.getReferenceType().isCall()) continue;
                        Function callee = currentProgram.getFunctionManager().getFunctionAt(ref.getToAddress());
                        if (callee == null) callee = currentProgram.getFunctionManager().getFunctionContaining(ref.getToAddress());
                        if (callee != null && !selected.containsKey(callee.getEntryPoint())) {
                            selected.put(callee.getEntryPoint(), callee);
                            depths.put(callee.getEntryPoint(), 1);
                        }
                    }
                }
            }

            out.println("## Function decompilation");
            out.println();
            out.println("- Selected functions: " + selected.size());
            out.println("- Direct callee expansion depth: " + MAX_DEPTH);
            out.println();

            DecompInterface decompiler = new DecompInterface();
            decompiler.setOptions(new DecompileOptions());
            decompiler.openProgram(currentProgram);
            try {
                int index = 0;
                for (Map.Entry<Address, Function> item : selected.entrySet()) {
                    monitor.checkCancelled();
                    Function f = item.getValue();
                    index++;
                    out.println("### " + index + ". " + f.getName() + " at " + f.getEntryPoint());
                    out.println();
                    long entryRva = f.getEntryPoint().subtract(currentProgram.getImageBase());
                    out.println("- Entry RVA: 0x" + Long.toHexString(entryRva));
                    out.println("- Body bytes: " + f.getBody().getNumAddresses());
                    out.println("- Call depth: " + depths.get(item.getKey()));
                    DecompileResults result = decompiler.decompileFunction(f, 15, monitor);
                    if (result != null && result.decompileCompleted() && result.getDecompiledFunction() != null) {
                        out.println();
                        out.println("~~~c");
                        out.println(result.getDecompiledFunction().getC());
                        out.println("~~~");
                    } else {
                        out.println();
                        out.println("Decompilation unavailable: " + (result == null ? "no result" : result.getErrorMessage()));
                    }
                    out.println();
                }

            out.println("## Callsite instruction windows for VTMG named-tensor construction");
            out.println();
            out.println("These windows capture the owner-to-loader and loader-to-matrix-builder call boundaries. They preserve the nearby Win64 register/stack setup and a short post-call window; they do not assign semantic tensor axes or prove later forward-operator consumption.");
            out.println();
            Function vtmgOwner = currentProgram.getFunctionManager().getFunctionAt(toAddr("18008d470"));
            Function vtmgLoader = currentProgram.getFunctionManager().getFunctionAt(toAddr("180068190"));
            Function vtmgMatrixBuilder = currentProgram.getFunctionManager().getFunctionAt(toAddr("180064670"));
            if (vtmgOwner == null) {
                out.println("- Func_4cd84bb7 at 0x18008d470 was not recovered.");
                out.println();
            } else if (vtmgLoader == null) {
                out.println("- FUN_180068190 was not recovered.");
                out.println();
            } else {
                writeCallsiteInstructionWindows(out, vtmgOwner, vtmgLoader.getEntryPoint(),
                    "Func_4cd84bb7 -> FUN_180068190 (owner, model object, selector, context)");
            }
            if (vtmgLoader == null) {
                out.println("- FUN_180068190 was not recovered; matrix-builder callsites unavailable.");
                out.println();
            } else if (vtmgMatrixBuilder == null) {
                out.println("- FUN_180064670 was not recovered; matrix-builder callsites unavailable.");
                out.println();
            } else {
                writeCallsiteInstructionWindows(out, vtmgLoader, vtmgMatrixBuilder.getEntryPoint(),
                    "FUN_180068190 -> FUN_180064670 (typed tensor payload and dimensions)");
            }

            out.println("## Callsite instruction windows for the post-residual output path");
            out.println();
            out.println("The windows preserve Win64 register and stack setup immediately before each call. This supplements high-level decompilation, which can omit stack-passed arguments when wrappers are involved.");
            out.println();
            Function renderOwner = currentProgram.getFunctionManager().getFunctionAt(toAddr("1800c7ad0"));
            if (renderOwner == null) {
                out.println("- FUN_1800c7ad0 was not recovered.");
            } else {
                String[][] targets = {
                    {"1800c3930", "multipart/carrier interpolation wrapper"},
                    {"1800d52b0", "AVX2 complex modulation accumulator"},
                    {"1800d5610", "general complex modulation accumulator"},
                    {"1800cea30", "carrier affine vector path A"},
                    {"1800ceba0", "carrier affine vector path B"},
                    {"1800c7920", "global normalization operator"},
                    {"1800c5260", "Dense projection operator"},
                    {"18012c740", "terminal spectral inverse/overlap operator"}
                };
                for (String[] target : targets) {
                    Address targetAddress = toAddr(target[0]);
                    out.println("### " + targetAddress + " — " + target[1]);
                    out.println();
                    InstructionIterator instructions =
                        currentProgram.getListing().getInstructions(renderOwner.getBody(), true);
                    ArrayDeque<Instruction> previous = new ArrayDeque<>();
                    int calls = 0;
                    while (instructions.hasNext()) {
                        monitor.checkCancelled();
                        Instruction instruction = instructions.next();
                        boolean match = false;
                        for (Reference reference : instruction.getReferencesFrom()) {
                            if (reference.getReferenceType().isCall() &&
                                reference.getToAddress().equals(targetAddress)) {
                                match = true;
                                break;
                            }
                        }
                        if (match) {
                            calls++;
                            out.println("Callsite: " + instruction.getAddress());
                            out.println("~~~asm");
                            for (Instruction prior : previous) {
                                out.println(prior.getAddress() + "  " + prior.toString());
                            }
                            out.println(instruction.getAddress() + "  " + instruction.toString());
                            out.println("~~~");
                            out.println();
                        }
                        previous.addLast(instruction);
                        while (previous.size() > 56) previous.removeFirst();
                    }
                    if (calls == 0) out.println("- No direct call instruction recovered.");
                    out.println();
                }
            }
            } finally {
                decompiler.dispose();
            }
        }
        println("S5API model runtime report written: " + output.getAbsolutePath());
    }

    private void writeCallsiteInstructionWindows(
        PrintWriter out,
        Function caller,
        Address targetAddress,
        String description
    ) throws Exception {
        out.println("### " + description);
        out.println();
        ArrayList<Instruction> instructions = new ArrayList<>();
        InstructionIterator iterator =
            currentProgram.getListing().getInstructions(caller.getBody(), true);
        while (iterator.hasNext()) {
            monitor.checkCancelled();
            instructions.add(iterator.next());
        }

        int callCount = 0;
        for (int index = 0; index < instructions.size(); index++) {
            Instruction instruction = instructions.get(index);
            boolean matches = false;
            for (Reference reference : instruction.getReferencesFrom()) {
                if (reference.getReferenceType().isCall() &&
                    reference.getToAddress().equals(targetAddress)) {
                    matches = true;
                    break;
                }
            }
            if (!matches) continue;

            callCount++;
            int start = Math.max(0, index - 28);
            int end = Math.min(instructions.size() - 1, index + 8);
            out.println("Callsite: " + instruction.getAddress());
            out.println("~~~asm");
            for (int windowIndex = start; windowIndex <= end; windowIndex++) {
                Instruction windowInstruction = instructions.get(windowIndex);
                String marker = windowIndex == index ? "  ; CALL" : "";
                out.println(windowInstruction.getAddress() + "  " +
                    windowInstruction.toString() + marker);
            }
            out.println("~~~");
            out.println();
        }

        if (callCount == 0) {
            out.println("- No direct call instruction recovered in " + caller.getName() + ".");
            out.println();
        }
    }
}
