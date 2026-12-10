// Focused static trace for the model-populated S5API render root.
// No S5API target code is executed by this script.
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
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.Map;

public class ExportS5RootScalarTrace extends GhidraScript {
    private Function functionAt(String hex) {
        Address address = toAddr(hex);
        Function f = currentProgram.getFunctionManager().getFunctionAt(address);
        return f != null ? f : currentProgram.getFunctionManager().getFunctionContaining(address);
    }

    @Override
    public void run() throws Exception {
        String[] args = getScriptArgs();
        if (args.length < 1) throw new IllegalArgumentException("Usage: ExportS5RootScalarTrace.java <output.md>");
        File output = new File(args[0]);
        if (output.getParentFile() != null) output.getParentFile().mkdirs();

        String[] seeds = {
            "1800ced10", "1800bc5e0", "1800d4bf0", "1800d5a00",
            "1800b8d20", "1800b8f60", "1800af170", "1800af230",
            "1800bca40", "1800cdbb0", "1800d4a90", "1800d4610",
            "1800cd0f0", "1800c1a30", "1800ccdb0", "180013830", "180019630",
            "1800e2070", "1800e23f0", "1800e6670",
            "1800dc0a0", "1800b6a20", "1800b6d40",
            "18009c9e0", "18009b7b0", "180035b70", "180059c90",
            "1800c7ad0", "18012b4a0", "18012b140", "18012b320",
            "18012b470", "18012b450", "1800ced10",
            // Model-mode selection and native selected-context property lookup.
            "1800873a0", "180023600", "180023760", "180020a80",
            "18001f310", "180025ec0", "180006970", "18000fdc0",
            "18000fe00", "180081940"
        };
        LinkedHashMap<Address, Function> selected = new LinkedHashMap<>();
        for (String hex : seeds) {
            monitor.checkCancelled();
            Function f = functionAt(hex);
            if (f != null) selected.put(f.getEntryPoint(), f);
        }

        try (PrintWriter out = new PrintWriter(Files.newBufferedWriter(output.toPath(), StandardCharsets.UTF_8))) {
            out.println("# S5API render-root scalar population trace");
            out.println();
            out.println("> Static Ghidra decompilation of the supplied S5API.dll. No target function is executed.");
            out.println();
            out.println("- Program: " + currentProgram.getName());
            out.println("- Architecture: " + currentProgram.getLanguage().getLanguageID().getIdAsString());
            out.println("- Image base: " + currentProgram.getImageBase());
            out.println();

            out.println("## Direct callers of render-root constructor and transform setup");
            out.println();
            out.println("| Target | Caller | Call site |");
            out.println("|---:|---|---:|");
            String[] targets = {
                "1800bca40", "1800ced10", "1800d5a00", "1800af170",
                "1800cd0f0", "1800c1a30", "1800ccdb0", "180013830", "180019630",
                "1800dc0a0", "1800b6a20", "1800b6d40",
                "18009c9e0", "18009b7b0", "180035b70", "180059c90",
                "1800c7ad0", "18012b4a0", "18012b140", "18012b320",
                "18012b470", "18012b450", "1800ced10"
            };
            for (String hex : targets) {
                Address target = toAddr(hex);
                ReferenceIterator refs = currentProgram.getReferenceManager().getReferencesTo(target);
                while (refs.hasNext()) {
                    Reference ref = refs.next();
                    if (!ref.getReferenceType().isCall()) continue;
                    Function caller = currentProgram.getFunctionManager().getFunctionContaining(ref.getFromAddress());
                    if (caller != null) out.printf("| %s | %s at %s | %s |%n", target, caller.getName(), caller.getEntryPoint(), ref.getFromAddress());
                }
            }
            out.println();

            Function rootBuilder = functionAt("1800ced10");
            if (rootBuilder != null) {
                out.println("## Instructions immediately before FUN_1800ced10 calls FUN_1800d5a00");
                out.println();
                Address target = toAddr("1800d5a00");
                InstructionIterator iterator = currentProgram.getListing().getInstructions(rootBuilder.getBody(), true);
                ArrayDeque<Instruction> prior = new ArrayDeque<>();
                int count = 0;
                while (iterator.hasNext()) {
                    monitor.checkCancelled();
                    Instruction ins = iterator.next();
                    boolean call = false;
                    for (Reference ref : ins.getReferencesFrom()) {
                        if (ref.getReferenceType().isCall() && ref.getToAddress().equals(target)) { call = true; break; }
                    }
                    if (call) {
                        count++;
                        out.println("Callsite: " + ins.getAddress());
                        out.println("~~~asm");
                        for (Instruction p : prior) out.println(p.getAddress() + "  " + p.toString());
                        out.println(ins.getAddress() + "  " + ins.toString());
                        out.println("~~~");
                        out.println();
                    }
                    prior.addLast(ins);
                    while (prior.size() > 96) prior.removeFirst();
                }
                if (count == 0) out.println("No direct call instruction found.");
                out.println();
            }

            out.println("## Model-mode string constants referenced by Func_47a12a73");
            out.println();
            dumpBytes(out, "18019cd44", 64);
            dumpBytes(out, "18019bdb4", 64);
            out.println();
            out.println("## Mode-selection instruction window");
            out.println();
            dumpWindow(out, toAddr("1800874d0"), 0x20, 0x220);
            out.println();

            DecompInterface decompiler = new DecompInterface();
            decompiler.setOptions(new DecompileOptions());
            decompiler.openProgram(currentProgram);
            try {
                out.println("## Candidate references to conditional excitation-FFT gate fields");
            out.println();
            out.println("> This is a displacement-only candidate scan across S5API instructions. A matching immediate does not prove that the base register is the render-root pointer; every candidate requires call/dataflow correlation.");
            out.println();
            String[] gateOffsets = {
                "0x3400", "0x8b0", "0x8b9", "0x8bb",
                "0x36c8", "0x36c9", "0x3700", "0x3708",
                "0x638", "0x640", "0x648", "0x64c",
                "0x16a", "0x16b", "0x181", "0x182",
                "0x570", "0x5a8", "0x5ac", "0x604", "0x608",
                "0xd7c", "0xd7e", "0xd80", "0x3559"
            };
            LinkedHashMap<String, Integer> hitCounts = new LinkedHashMap<>();
            LinkedHashMap<String, ArrayList<String>> hitSamples = new LinkedHashMap<>();
            for (String offset : gateOffsets) {
                hitCounts.put(offset, 0);
                hitSamples.put(offset, new ArrayList<String>());
            }
            InstructionIterator allInstructions = currentProgram.getListing().getInstructions(true);
            while (allInstructions.hasNext()) {
                monitor.checkCancelled();
                Instruction ins = allInstructions.next();
                String text = ins.toString().toLowerCase();
                Function owner = currentProgram.getFunctionManager().getFunctionContaining(ins.getAddress());
                String functionName = owner == null ? "<no function>" : owner.getName() + "@" + owner.getEntryPoint();
                for (String offset : gateOffsets) {
                    if (!text.contains(offset)) continue;
                    hitCounts.put(offset, hitCounts.get(offset) + 1);
                    ArrayList<String> samples = hitSamples.get(offset);
                    if (samples.size() < 100) {
                        samples.add("| " + offset + " | " + functionName + " | " +
                            ins.getAddress() + " | `" + ins.toString().replace("|", "\\|") + "` |");
                    }
                }
            }
            for (String offset : gateOffsets) {
                out.println("### " + offset + " (" + hitCounts.get(offset) + " candidate instruction(s))");
                out.println();
                out.println("| Displacement candidate | Function | Address | Instruction |");
                out.println("|---|---|---:|---|");
                for (String sample : hitSamples.get(offset)) out.println(sample);
                out.println();
            }

            out.println("## Selected function decompilation");
                out.println();
                int index = 0;
                for (Map.Entry<Address, Function> entry : selected.entrySet()) {
                    monitor.checkCancelled();
                    Function f = entry.getValue();
                    index++;
                    out.println("### " + index + ". " + f.getName() + " at " + f.getEntryPoint());
                    out.println();
                    out.println("- Body bytes: " + f.getBody().getNumAddresses());
                    DecompileResults result = decompiler.decompileFunction(f, 45, monitor);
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
            } finally {
                decompiler.dispose();
            }
        }
        println("S5API root scalar report written: " + output.getAbsolutePath());
    }

    private void dumpWindow(PrintWriter out, Address center, int before, int after) {
        Address start;
        Address end;
        try {
            start = center.subtract(before);
            end = center.add(after);
        } catch (Exception error) {
            out.println("- Window unavailable: " + error.getMessage());
            return;
        }
        ghidra.program.model.listing.InstructionIterator iterator =
            currentProgram.getListing().getInstructions(
                new ghidra.program.model.address.AddressSet(start, end), true
            );
        while (iterator.hasNext()) {
            Instruction instruction = iterator.next();
            StringBuilder line = new StringBuilder(instruction.getAddress().toString())
                .append("  ").append(instruction.getMnemonicString());
            for (int i = 0; i < instruction.getNumOperands(); i++) {
                line.append(i == 0 ? "  " : ", ")
                    .append(instruction.getDefaultOperandRepresentation(i));
            }
            out.println("- " + line);
        }
        out.println();
    }


    private void dumpBytes(PrintWriter out, String hexAddress, int length) {
        Address address = toAddr(hexAddress);
        byte[] bytes = new byte[length];
        out.println("### Data at " + address + " (" + length + " bytes)");
        try {
            currentProgram.getMemory().getBytes(address, bytes);
            StringBuilder hex = new StringBuilder();
            StringBuilder ascii = new StringBuilder();
            for (byte value : bytes) {
                int b = value & 0xff;
                if (hex.length() > 0) hex.append(' ');
                hex.append(String.format("%02x", b));
                ascii.append(b >= 0x20 && b <= 0x7e ? (char)b : '.');
            }
            out.println("- bytes: " + hex);
            out.println("- ASCII: " + ascii);
            ghidra.program.model.listing.Data data = currentProgram.getListing().getDataAt(address);
            if (data != null) {
                out.println("- data type: " + data.getDataType().getDisplayName());
                out.println("- defined value: " + data.getDefaultValueRepresentation());
            }
        } catch (Exception error) {
            out.println("- read failed: " + error.getMessage());
        }
        out.println();
    }

}
