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
        "18013a600", // RD_BLAS_AUTO_ISA dispatcher and tier selection
        "18013a2a0", // AVX-512 wrapper forwarding arguments to the AVX-512 worker
        "180163a60", // AVX-512 worker: dimension routing and GEMM backend selection
        "180169810", // AVX2 general column dispatcher and output-flag preparation
        "1801689f0", // AVX2 16-column helper
        "180169220", // AVX2 8-column remainder kernel
        "18016bae0", // AVX2 16-column helper four-row inner kernel
        "18016bf50", // inner worker called by AVX2 24-column kernel
        "18016c500", // AVX2 narrow tail kernel
        "180168dd0", // AVX2 24-column helper
        "180176910", // SSE2 grouped-column helper
        "1801734a0", // SSE2 12-column main helper
        "180174280", // SSE2 8-column remainder helper
        "180173c10", // SSE2 4-column remainder helper
        "180176e30", // SSE2 1-3 column scalar-width tail helper
        "180161d30", // AVX-512 8-row inner kernel
        "180161c60", // AVX-512 short row-tail kernel
        "180158030", // AVX-512 alternate-family one-row tail kernel
        "180156840", // AVX-512 primary-family two-row tail kernel
        "180158170", // AVX-512 alternate-family two-row tail kernel
        "180156c90", // AVX-512 primary-family three-row tail kernel
        "1801586f0", // AVX-512 alternate-family three-row tail kernel
        "180156e90", // AVX-512 primary-family four-row tail kernel
        "180158990", // AVX-512 alternate-family four-row tail kernel
        "180157100", // AVX-512 primary-family five-row tail kernel
        "180158c70", // AVX-512 alternate-family five-row tail kernel
        "180157400", // AVX-512 primary-family six-row tail kernel
        "180158fb0", // AVX-512 alternate-family six-row tail kernel
        "180157790", // AVX-512 primary-family seven-row tail kernel
        "180159340", // AVX-512 alternate-family seven-row tail kernel
        "1801623d0"  // AVX-512 8-column dispatcher: enumerate all direct callers and flag setup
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
            out.println("## AVX-512 dispatcher DATA-reference slot inspection");
            out.println();
            dumpBytes(out, "180a5e62c", 0x40);
            dumpDataReferences(out, "180a5e62c");
            out.println();
            out.println("## Conditional projection capability cache references");
            out.println();
            dumpDataReferences(out, "1801d5cf8");
            out.println();
            out.println("## Exact x64 call-site windows");
            out.println();
            out.println("### AVX2 output-flag derivation before 24-column call");
            dumpWindow(out, toAddr("180169981"), 0x50, 0x70);
            dumpWindow(out, toAddr("180169a25"), 0x70, 0x30);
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
            out.println("## ISA GEMM low-level helper instruction windows");
            out.println();
            String[] instructionSeeds = {
                "180161d30", "180161c60", "180159730", "180169810",
                "180168dd0", "1801689f0", "180169220", "18016c500",
                "180176910", "18016bf50"
            };
            for (String hex : instructionSeeds) {
                out.println("### Instructions at " + hex);
                dumpWindow(out, toAddr(hex), 0, 0x180);
                out.println();
            }
            out.println("## AVX2 tail FMA instruction sites");
            out.println();
            dumpWindow(out, toAddr("18016cf6b"), 0x40, 0x40);
            dumpWindow(out, toAddr("18016cf7d"), 0x40, 0x40);
            out.println();
            out.println("## AVX2 four-row worker final output instructions");
            out.println();
            dumpWindow(out, toAddr("18016c324"), 0x10, 0x1a0);
            out.println();
            out.println("## Complete raw instruction body: FUN_18016bae0");
            out.println();
            Function avx2SixteenInner = currentProgram.getFunctionManager().getFunctionAt(toAddr("18016bae0"));
            dumpFunctionInstructions(out, avx2SixteenInner);
            out.println();
            out.println("## Complete raw instruction body: FUN_180169220");
            out.println();
            Function avx2EightKernel = currentProgram.getFunctionManager().getFunctionAt(toAddr("180169220"));
            dumpFunctionInstructions(out, avx2EightKernel);
            out.println();
            out.println("## Complete raw instruction body: FUN_1801734a0");
            out.println();
            Function sseTwelveKernel = currentProgram.getFunctionManager().getFunctionAt(toAddr("1801734a0"));
            dumpFunctionInstructions(out, sseTwelveKernel);
            out.println();
            out.println("## Complete raw instruction body: FUN_180174280");
            out.println();
            Function sseEightKernel = currentProgram.getFunctionManager().getFunctionAt(toAddr("180174280"));
            dumpFunctionInstructions(out, sseEightKernel);
            out.println();
            out.println("## Complete raw instruction body: FUN_180173c10");
            out.println();
            Function sseFourKernel = currentProgram.getFunctionManager().getFunctionAt(toAddr("180173c10"));
            dumpFunctionInstructions(out, sseFourKernel);
            out.println();
            out.println("## Complete raw instruction body: FUN_180163390");
            out.println();
            Function avx512WideDispatcher = currentProgram.getFunctionManager().getFunctionAt(toAddr("180163390"));
            dumpFunctionInstructions(out, avx512WideDispatcher);
            out.println();
            out.println("## Complete raw instruction body: FUN_180163a60");
            out.println();
            Function avx512Worker = currentProgram.getFunctionManager().getFunctionAt(toAddr("180163a60"));
            dumpFunctionInstructions(out, avx512Worker);
            out.println();
            out.println("## Complete raw instruction body: FUN_180157ba0");
            out.println();
            Function avx512EightAlt = currentProgram.getFunctionManager().getFunctionAt(toAddr("180157ba0"));
            dumpFunctionInstructions(out, avx512EightAlt);
            out.println();
            out.println("## Complete raw instruction body: FUN_180156840");
            out.println();
            Function avx512TwoRowPrimary = currentProgram.getFunctionManager().getFunctionAt(toAddr("180156840"));
            dumpFunctionInstructions(out, avx512TwoRowPrimary);
            out.println();
            out.println("## Complete raw instruction body: FUN_180158170");
            out.println();
            Function avx512TwoRowAlt = currentProgram.getFunctionManager().getFunctionAt(toAddr("180158170"));
            dumpFunctionInstructions(out, avx512TwoRowAlt);
            out.println();
            out.println("## Complete raw instruction body: FUN_180156c90");
            out.println();
            Function avx512ThreeRowPrimary = currentProgram.getFunctionManager().getFunctionAt(toAddr("180156c90"));
            dumpFunctionInstructions(out, avx512ThreeRowPrimary);
            out.println();
            out.println("## Complete raw instruction body: FUN_1801586f0");
            out.println();
            Function avx512ThreeRowAlt = currentProgram.getFunctionManager().getFunctionAt(toAddr("1801586f0"));
            dumpFunctionInstructions(out, avx512ThreeRowAlt);
            out.println();
            out.println("## Complete raw instruction body: FUN_180156e90");
            out.println();
            Function avx512FourRowPrimary = currentProgram.getFunctionManager().getFunctionAt(toAddr("180156e90"));
            dumpFunctionInstructions(out, avx512FourRowPrimary);
            out.println();
            out.println("## Complete raw instruction body: FUN_180158990");
            out.println();
            Function avx512FourRowAlt = currentProgram.getFunctionManager().getFunctionAt(toAddr("180158990"));
            dumpFunctionInstructions(out, avx512FourRowAlt);
            out.println();
            out.println("## Complete raw instruction body: FUN_180157100");
            out.println();
            Function avx512FiveRowPrimary = currentProgram.getFunctionManager().getFunctionAt(toAddr("180157100"));
            dumpFunctionInstructions(out, avx512FiveRowPrimary);
            out.println();
            out.println("## Complete raw instruction body: FUN_180158c70");
            out.println();
            Function avx512FiveRowAlt = currentProgram.getFunctionManager().getFunctionAt(toAddr("180158c70"));
            dumpFunctionInstructions(out, avx512FiveRowAlt);
            out.println();
            out.println("## Complete raw instruction body: FUN_180157400");
            out.println();
            Function avx512SixRowPrimary = currentProgram.getFunctionManager().getFunctionAt(toAddr("180157400"));
            dumpFunctionInstructions(out, avx512SixRowPrimary);
            out.println();
            out.println("## Complete raw instruction body: FUN_180158fb0");
            out.println();
            Function avx512SixRowAlt = currentProgram.getFunctionManager().getFunctionAt(toAddr("180158fb0"));
            dumpFunctionInstructions(out, avx512SixRowAlt);
            out.println();
            out.println("## Complete raw instruction body: FUN_180157790");
            out.println();
            Function avx512SevenRowPrimary = currentProgram.getFunctionManager().getFunctionAt(toAddr("180157790"));
            dumpFunctionInstructions(out, avx512SevenRowPrimary);
            out.println();
            out.println("## Complete raw instruction body: FUN_180159340");
            out.println();
            Function avx512SevenRowAlt = currentProgram.getFunctionManager().getFunctionAt(toAddr("180159340"));
            dumpFunctionInstructions(out, avx512SevenRowAlt);
            out.println();
            out.println("## Complete raw instruction body: FUN_180158030");
            out.println();
            Function avx512AltTail = currentProgram.getFunctionManager().getFunctionAt(toAddr("180158030"));
            dumpFunctionInstructions(out, avx512AltTail);
            out.println();
            out.println("## Complete raw instruction body: FUN_180159730");
            out.println();
            Function avx512EightInner = currentProgram.getFunctionManager().getFunctionAt(toAddr("180159730"));
            dumpFunctionInstructions(out, avx512EightInner);
            out.println();
            out.println("## Complete raw instruction body: FUN_1801623d0");
            out.println();
            Function avx512EightKernel = currentProgram.getFunctionManager().getFunctionAt(toAddr("1801623d0"));
            dumpFunctionInstructions(out, avx512EightKernel);
            out.println();
            out.println("## Complete raw instruction body: FUN_180162da0");
            out.println();
            Function avx512MidWorker = currentProgram.getFunctionManager().getFunctionAt(toAddr("180162da0"));
            dumpFunctionInstructions(out, avx512MidWorker);
            out.println();
            out.println("## Complete raw instruction body: FUN_180176e30");
            out.println();
            Function sseTailKernel = currentProgram.getFunctionManager().getFunctionAt(toAddr("180176e30"));
            dumpFunctionInstructions(out, sseTailKernel);
            out.println();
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

    private void dumpFunctionInstructions(PrintWriter out, Function function) {
        if (function == null) {
            out.println("- Function not recovered.");
            return;
        }
        out.println("- Function: " + function.getName() + " at " + function.getEntryPoint());
        out.println("- Prototype: " + prototype(function));
        InstructionIterator it = currentProgram.getListing().getInstructions(function.getBody(), true);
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
        out.println("- Instruction count: " + count);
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
