// Focused static trace for S5API frame-stage records, ring allocation,
// and fast-exp activation callsites. No target code is executed.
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

public class ExportS5FrameStageTrace extends GhidraScript {
    private static final String[] TARGETS = {
        "180060270", // frame-state and stage-record constructor
        "18005cba0", // history-ring workspace allocator
        "18001e360", // nested descriptor/operator constructor helper
        "18005e120", // stage side-input materializer
        "1800656e0", // stage subobject/descriptor helper
        "18004d660", // initial frame feature width
        "18003be50", // fast-exp approximation
        "180076080", // frame-state preparation
        "180077520"  // branch-indexed vector projection
    };

    private final LinkedHashMap<Address, Function> selected = new LinkedHashMap<>();

    @Override
    public void run() throws Exception {
        String[] args = getScriptArgs();
        if (args.length < 1) throw new IllegalArgumentException(
            "Usage: ExportS5FrameStageTrace.java <output.md>");
        File output = new File(args[0]);
        if (output.getParentFile() != null) output.getParentFile().mkdirs();

        try (PrintWriter out = new PrintWriter(Files.newBufferedWriter(
                output.toPath(), StandardCharsets.UTF_8))) {
            out.println("# S5API frame-stage focused static trace");
            out.println();
            out.println("> Ghidra static analysis only; no target code is executed.");
            out.println();
            out.println("- Program: " + currentProgram.getName());
            out.println("- Language: " + currentProgram.getLanguage().getLanguageID());
            out.println("- Image base: " + currentProgram.getImageBase());
            out.println();

            out.println("## Target functions");
            out.println();
            out.println("| Address | Function | Body bytes |");
            out.println("|---:|---|---:|");
            for (String hex : TARGETS) {
                monitor.checkCancelled();
                Function function = functionAt(hex);
                if (function == null) {
                    out.printf("| %s | not recovered | - |%n", hex);
                    continue;
                }
                selected.put(function.getEntryPoint(), function);
                out.printf("| %s | %s | %d |%n",
                    hex, function.getName(), function.getBody().getNumAddresses());
            }
            out.println();

            out.println("## Direct callsites between frame-stage helpers");
            out.println();
            out.println("| Target | Caller | Call site |");
            out.println("|---:|---|---:|");
            for (String hex : TARGETS) {
                Address address = toAddr(hex);
                ReferenceIterator refs = currentProgram.getReferenceManager()
                    .getReferencesTo(address);
                while (refs.hasNext()) {
                    monitor.checkCancelled();
                    Reference ref = refs.next();
                    if (!ref.getReferenceType().isCall()) continue;
                    Function caller = currentProgram.getFunctionManager()
                        .getFunctionContaining(ref.getFromAddress());
                    if (caller == null) continue;
                    out.printf("| %s | %s at %s | %s |%n",
                        address, caller.getName(), caller.getEntryPoint(),
                        ref.getFromAddress());
                    if (!selected.containsKey(caller.getEntryPoint())) {
                        selected.put(caller.getEntryPoint(), caller);
                    }
                }
            }
            out.println();

            out.println("## Fast-exp callsite instruction windows");
            out.println();
            out.println("Each window includes the 16 instructions immediately before the call");
            out.println("and 5 after it. This captures register setup, including XMM0.");
            out.println();
            Address expAddress = toAddr("18003be50");
            ReferenceIterator expRefs =
                currentProgram.getReferenceManager().getReferencesTo(expAddress);
            int expCalls = 0;
            while (expRefs.hasNext()) {
                monitor.checkCancelled();
                Reference ref = expRefs.next();
                if (!ref.getReferenceType().isCall()) continue;
                Function caller = currentProgram.getFunctionManager()
                    .getFunctionContaining(ref.getFromAddress());
                if (caller == null) continue;
                ArrayList<Instruction> instructions = instructionsOf(caller);
                int callIndex = -1;
                for (int i = 0; i < instructions.size(); i++) {
                    if (instructions.get(i).getAddress().equals(ref.getFromAddress())) {
                        callIndex = i;
                        break;
                    }
                }
                if (callIndex < 0) continue;
                expCalls++;
                out.println("### " + caller.getName() + " at " +
                    caller.getEntryPoint() + ", call " + ref.getFromAddress());
                out.println();
                out.println("| Address | Instruction |");
                out.println("|---:|---|");
                int begin = Math.max(0, callIndex - 16);
                int end = Math.min(instructions.size(), callIndex + 6);
                for (int i = begin; i < end; i++) {
                    Instruction instruction = instructions.get(i);
                    out.printf("| %s | `%s` |%n",
                        instruction.getAddress(), instruction.toString());
                }
                out.println();
            }
            if (expCalls == 0) out.println("- No direct fast-exp call references recovered.\n");

            out.println("## S5 BlockMatrix virtual tables");
            out.println();
            out.println("The constructor FUN_18001e360 installs these vftables on the");
            out.println("model-backed stage operator objects. Slots are listed by byte offset.");
            out.println();
            out.println("| Class | Vtable | Slot | Target | Function |");
            out.println("|---|---:|---:|---:|---|");
            int matrixVtableCount = 0;
            ghidra.program.model.symbol.SymbolIterator symbols =
                currentProgram.getSymbolTable().getAllSymbols(true);
            while (symbols.hasNext()) {
                monitor.checkCancelled();
                ghidra.program.model.symbol.Symbol symbol = symbols.next();
                String symbolName = symbol.getName();
                if (!symbolName.contains("BlockMatrix16") &&
                    !symbolName.contains("BlockMatrix32")) continue;
                if (!symbolName.contains("vftable")) continue;
                matrixVtableCount++;
                Address vtableAddress = symbol.getAddress();
                out.println("### " + symbolName + " at " + vtableAddress);
                out.println();
                for (int offset = 0; offset <= 0x50; offset += 8) {
                    try {
                        long pointer = currentProgram.getMemory().getLong(
                            vtableAddress.add(offset));
                        Address targetAddress = toAddr(Long.toHexString(pointer));
                        Function targetFunction = currentProgram.getFunctionManager()
                            .getFunctionAt(targetAddress);
                        if (targetFunction == null) {
                            targetFunction = currentProgram.getFunctionManager()
                                .getFunctionContaining(targetAddress);
                        }
                        String targetName = targetFunction == null
                            ? "not recovered" : targetFunction.getName();
                        out.printf("| %s | %s | +0x%02x | %s | %s |%n",
                            symbolName, vtableAddress, offset, targetAddress, targetName);
                        if (targetFunction != null &&
                            !selected.containsKey(targetFunction.getEntryPoint())) {
                            selected.put(targetFunction.getEntryPoint(), targetFunction);
                        }
                    } catch (Exception exception) {
                        out.printf("| %s | %s | +0x%02x | unreadable | %s |%n",
                            symbolName, vtableAddress, offset, exception.getMessage());
                    }
                }
                out.println();
            }
            if (matrixVtableCount == 0) {
                out.println("- No named BlockMatrix16/32 vftable symbols were recovered.");
                out.println();
            }

            DecompInterface decompiler = new DecompInterface();
            decompiler.setOptions(new DecompileOptions());
            decompiler.openProgram(currentProgram);
            try {
                out.println("## Selected function decompilation");
                out.println();
                int index = 0;
                for (Function function : selected.values()) {
                    monitor.checkCancelled();
                    out.println("### " + (++index) + ". " + function.getName() +
                        " at " + function.getEntryPoint());
                    out.println();
                    out.println("- Prototype: " + function.getReturnType().getDisplayName() +
                        " " + function.getName() + "(" + parameters(function) + ")");
                    out.println("- Body bytes: " + function.getBody().getNumAddresses());
                    DecompileResults result = decompiler.decompileFunction(
                        function, 45, monitor);
                    if (result != null && result.decompileCompleted() &&
                        result.getDecompiledFunction() != null) {
                        out.println();
                        out.println("```c");
                        out.println(result.getDecompiledFunction().getC());
                        out.println("```");
                    } else {
                        out.println();
                        out.println("Decompilation unavailable: " +
                            (result == null ? "no result" : result.getErrorMessage()));
                    }
                    out.println();
                }
            } finally {
                decompiler.dispose();
            }
        }
        println("Focused frame-stage trace written: " + output.getAbsolutePath());
    }

    private Function functionAt(String hex) {
        Address address = toAddr(hex);
        Function function = currentProgram.getFunctionManager().getFunctionAt(address);
        if (function == null) {
            function = currentProgram.getFunctionManager().getFunctionContaining(address);
        }
        return function;
    }

    private ArrayList<Instruction> instructionsOf(Function function) throws Exception {
        ArrayList<Instruction> instructions = new ArrayList<>();
        InstructionIterator iterator = currentProgram.getListing()
            .getInstructions(function.getBody(), true);
        while (iterator.hasNext()) {
            monitor.checkCancelled();
            instructions.add(iterator.next());
        }
        return instructions;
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
