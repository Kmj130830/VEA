import ghidra.app.decompiler.DecompInterface;
import ghidra.app.decompiler.DecompileOptions;
import ghidra.app.decompiler.DecompileResults;
import ghidra.app.script.GhidraScript;
import ghidra.program.model.address.Address;
import ghidra.program.model.address.AddressSet;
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

/** Static-only S5API typed-object, key lookup and tensor decode trace. */
public class ExportS5ModelObjectTree extends GhidraScript {
    private static final int WINDOW_BEFORE = 0x100;
    private static final int WINDOW_AFTER = 0x30;
    private static final int MAX_CALLERS = 80;
    private static final String[] SEEDS = {
        "180162920", // AVX-512 main 12-column helper
        "1801623d0", // AVX-512 main 8-column/tail helper
        "180169810", // AVX2 general GEMM kernel
        "1801684d0", // AVX2 short-K helper
        "1801734a0", // SSE2 12-column kernel
        "180174280", // SSE2 8-column kernel
        "180173c10", // SSE2 4-column kernel
        "180176e30", // SSE2 scalar-tail kernel
        "180163390", // AVX-512 large-width dispatcher
        "180162da0", // AVX-512 medium-width dispatcher
        "18016d010", // AVX2 general dispatcher
        "1801746d0", // SSE2 general dispatcher
        "18015a9e0", // AVX-512 N=1 kernel
        "180169bf0", // AVX2 N=1 kernel
        "180174ac0", // SSE2 N=1 kernel
        "180163a60", // AVX-512 backend worker
        "180170d40", // AVX2 backend worker
        "180177690", // SSE2 backend worker
        "1801832e0", // NEON-labelled backend worker
        "180143460"  // scalar backend worker
    };

    @Override
    public void run() throws Exception {
        String[] args = getScriptArgs();
        if (args.length < 1) throw new IllegalArgumentException("Usage: ExportS5ModelObjectTree.java <output.md>");
        File output = new File(args[0]);
        if (output.getParentFile() != null) output.getParentFile().mkdirs();
        LinkedHashMap<Address, Function> selected = new LinkedHashMap<>();
        try (PrintWriter out = new PrintWriter(Files.newBufferedWriter(output.toPath(), StandardCharsets.UTF_8))) {
            out.println("# S5API typed model-object and tensor lookup trace");
            out.println();
            out.println("> Ghidra static analysis only. The supplied Windows DLL is not executed.");
            out.println("- Program: " + currentProgram.getName());
            out.println("- Architecture: " + currentProgram.getLanguage().getLanguageID().getIdAsString());
            out.println("- Image base: " + currentProgram.getImageBase());
            out.println();

            out.println("## Seed functions and callers");
            out.println();
            for (String hex : SEEDS) {
                monitor.checkCancelled();
                Address address = toAddr(hex);
                Function f = currentProgram.getFunctionManager().getFunctionAt(address);
                if (f == null) f = currentProgram.getFunctionManager().getFunctionContaining(address);
                out.println("### 0x" + hex + (f == null ? " (not recovered)" : " " + f.getName()));
                if (f == null) { out.println(); continue; }
                selected.put(f.getEntryPoint(), f);
                out.println("- Entry: " + f.getEntryPoint());
                out.println("- Prototype: " + prototype(f));
                out.println("- Body bytes: " + f.getBody().getNumAddresses());
                ReferenceIterator refs = currentProgram.getReferenceManager().getReferencesTo(f.getEntryPoint());
                int count = 0;
                while (refs.hasNext() && count < MAX_CALLERS) {
                    Reference ref = refs.next();
                    Function caller = currentProgram.getFunctionManager().getFunctionContaining(ref.getFromAddress());
                    out.println("- Caller: " + (caller == null ? "<unknown>" : caller.getName()) +
                        " at " + ref.getFromAddress() + " [" + ref.getReferenceType() + "]");
                    count++;
                }
                if (count == 0) out.println("- No direct callers recovered; indirect/data references may remain.");
                out.println();
            }

            out.println("## Decompiled seed functions");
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
                    out.println("- RVA: 0x" + Long.toHexString(f.getEntryPoint().subtract(currentProgram.getImageBase())));
                    out.println("- Prototype: " + prototype(f));
                    out.println("- Body bytes: " + f.getBody().getNumAddresses());
                    DecompileResults result = decompiler.decompileFunction(f, 60, monitor);
                    if (result != null && result.decompileCompleted() && result.getDecompiledFunction() != null) {
                        out.println();
                        out.println("~~~c");
                        out.println(result.getDecompiledFunction().getC());
                        out.println("~~~");
                    } else {
                        out.println("- Decompilation unavailable: " + (result == null ? "no result" : result.getErrorMessage()));
                    }
                    out.println();
                }
            } finally {
                decompiler.dispose();
            }

            out.println("## Raw marker constants");
            out.println();
            dumpBytes(out, "18019b770", 4);
            dumpBytes(out, "18019b778", 4);
            dumpBytes(out, "18019c178", 8);
            dumpBytes(out, "18019c180", 8);
            dumpBytes(out, "1801a0f3c", 8); // RD_BLAS_AUTO_ISA tier 0 token
            dumpBytes(out, "1801a0f44", 8); // RD_BLAS_AUTO_ISA tier 3 token
            dumpBytes(out, "1801a08f0", 24); // MRW_LNSTATS_SIMD key
            dumpBytes(out, "1801a0908", 24); // MRW_CONDPROJ_Q key
            dumpBytes(out, "1801a0918", 8);  // MRW_CONDPROJ_Q value token 1
            dumpBytes(out, "1801a0920", 8);  // MRW_CONDPROJ_Q value token 2
            dumpBytes(out, "1801a0928", 8);  // MRW_CONDPROJ_Q value token 3
            out.println();
            out.println("## Conditional projection capability cache references");
            out.println();
            dumpDataReferences(out, "1801d5cf8");
            out.println();
            out.println("## Exact x64 call-site windows");
            out.println();
            out.println("### Dispatch function body: FUN_18004f2d0");
            dumpWindow(out, toAddr("18004f2d0"), 0, 0x220);
            out.println();
            out.println("### FP32-to-FP16 packer body: FUN_180131320");
            dumpWindow(out, toAddr("180131320"), 0, 0xE0);
            out.println();
            out.println("### FP16 matrix-vector kernel body: FUN_180131220");
            dumpWindow(out, toAddr("180131220"), 0, 0x110);
            out.println();
            out.println("## SIMD GEMM inner-kernel instruction windows");
            out.println();
            String[] instructionSeeds = {
                "180162920", "1801623d0", "180169810", "1801684d0",
                "1801734a0", "180174280", "180173c10", "180176e30"
            };
            for (String hex : instructionSeeds) {
                out.println("### Instructions at " + hex);
                dumpWindow(out, toAddr(hex), 0, 0x180);
                out.println();
            }
            for (Map.Entry<Address, Function> item : selected.entrySet()) {
                monitor.checkCancelled();
                Function target = item.getValue();
                out.println("### Callers of " + target.getName() + " at " + target.getEntryPoint());
                ReferenceIterator refs = currentProgram.getReferenceManager().getReferencesTo(target.getEntryPoint());
                int count = 0;
                while (refs.hasNext() && count < MAX_CALLERS) {
                    Reference ref = refs.next();
                    dumpWindow(out, ref.getFromAddress(), WINDOW_BEFORE, WINDOW_AFTER);
                    count++;
                }
                if (count == 0) out.println("- No direct call references.");
                out.println();
            }
        }
        println("S5API model-object tree report written: " + output.getAbsolutePath());
    }

    private void dumpBytes(PrintWriter out, String hexAddress, int length) {
        Address address = toAddr(hexAddress);
        byte[] bytes = new byte[length];
        out.println("- " + address + ":");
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
            out.println("  - bytes: " + hex);
            out.println("  - ASCII: " + ascii);
            ghidra.program.model.listing.Data data = currentProgram.getListing().getDataAt(address);
            if (data != null) {
                out.println("  - data type: " + data.getDataType().getDisplayName());
                out.println("  - defined value: " + data.getDefaultValueRepresentation());
            }
        } catch (Exception e) {
            out.println("  - read failed: " + e.getMessage());
        }
    }

    private void dumpDataReferences(PrintWriter out, String hexAddress) {
        Address target = toAddr(hexAddress);
        ReferenceIterator refs = currentProgram.getReferenceManager().getReferencesTo(target);
        int count = 0;
        while (refs.hasNext() && count < MAX_CALLERS) {
            Reference ref = refs.next();
            Function source = currentProgram.getFunctionManager().getFunctionContaining(ref.getFromAddress());
            out.println("- Reference from " + (source == null ? "<unknown>" : source.getName()) +
                " at " + ref.getFromAddress() + " [" + ref.getReferenceType() + "]");
            dumpWindow(out, ref.getFromAddress(), WINDOW_BEFORE, WINDOW_AFTER);
            count++;
        }
        if (count == 0) out.println("- No direct data references recovered for " + target + ".");
    }

    private String prototype(Function f) {
        StringBuilder b = new StringBuilder(f.getReturnType().getDisplayName()).append(" ").append(f.getName()).append("(");
        ghidra.program.model.listing.Parameter[] params = f.getParameters();
        for (int i = 0; i < params.length; i++) {
            if (i > 0) b.append(", ");
            b.append(params[i].getDataType().getDisplayName()).append(" ").append(params[i].getName());
        }
        if (f.hasVarArgs()) { if (params.length > 0) b.append(", "); b.append("..."); }
        return b.append(")").toString();
    }

    private void dumpWindow(PrintWriter out, Address center, int before, int after) {
        Address start;
        Address end;
        try { start = center.subtract(before); end = center.add(after); }
        catch (Exception e) { out.println("- Window unavailable: " + e.getMessage()); return; }
        InstructionIterator it = currentProgram.getListing().getInstructions(new AddressSet(start, end), true);
        out.println("#### Call-site near " + center);
        int count = 0;
        while (it.hasNext()) {
            Instruction ins = it.next();
            StringBuilder line = new StringBuilder("- ").append(ins.getAddress()).append("  ").append(ins.getMnemonicString());
            for (int i = 0; i < ins.getNumOperands(); i++) {
                line.append(i == 0 ? "  " : ", ").append(ins.getDefaultOperandRepresentation(i));
            }
            out.println(line.toString());
            count++;
        }
        if (count == 0) out.println("- No decoded instructions in this window.");
    }
}
