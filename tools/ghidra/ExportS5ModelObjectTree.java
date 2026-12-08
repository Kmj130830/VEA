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
        "180068190", // model layer configuration entry
        "18005ebe0", // recurrent parameter reader
        "180064670", // matrix tensor loader
        "180006c80", // typed numeric-array conversion
        "1800656e0", // tagged F32/F16 tensor string parser
        "18000fec0", // typed-object property lookup
        "18000b100", // object insertion/access path
        "180010260", // MD5 key hash
        "1800103e0", // key/string conversion helper
        "18001b1f0", // key serialization helper
        "180024a90", // recurrent parameter name builder
        "180026f60", // object/key lookup predicate
        "18000f5f0", // Base64/numeric text parser
        "180083610", // digest/string stream formatter
        "18001acc0", // digest/string stream initializer
        "180010890", // stream/object construction helper
        "1800279f0", // stream finalization helper
        "180081940", // typed-object tree lookup
        "18000fe00", // tensor/object iterator accessor
        "180082d20", // numeric output buffer setup
        "18000f6d0", // text-to-number decode loop
        "18002aa90", // model root-object setup
        "180056f40", // enclosing model constructor
        "180060270", // tensor/module consumer
        "18005df50", // adjacent matrix preparation path
        "180065510", // adjacent matrix preparation path
        "18013aa00", // backend dispatch thunk
        "18013a850", // backend object factory
        "1800c7ad0", // candidate recurrent hot path
        "1800c1a30", // candidate recurrent hot path
        "1800c3740", // backend/operator registry path
        "180081e20", // ostream numeric-base manipulator used by the digest formatter
        "1800812a0", // MD5 block/final digest output helper
        "18007b700", // streambuf-to-string copy used by digest formatting
        "1800262e0", // S5_SIMD_TIER environment override parser
        "18004f2d0", // F16 converter and SIMD-tier dispatch selector
        "180130b70", // caller of cached S5_SIMD_TIER; selects a secondary backend path
        "180130fa0", // caller of cached S5_SIMD_TIER; contains a second feature gate
        "180011a30", // AVX/CPUID caller of the cached tier parser
        "18012e0d0", // depthwise-convolution kernel dispatcher using the cached tier
        "1801311d7", // lazy initializer that caches the MRW_CONDPROJ_Q capability result,
        "1800ced10", // consumer of FUN_1801311b0 cached conditional-projection capability
        "180131320", // conditional-projection FP32-to-FP16 packer
        "180131220", // runtime consumer of the packed conditional-projection matrix
        "1800c3840", // FP32 fallback used when the conditional-projection half path is disabled
        "18003cbe0", // cached S5_SIMD_TIER override initializer
        "180045130", // model-configured 16-bit scalar conversion callback provider
        "180054b50", // typed tensor destination allocation/setup
        "18001aa30", // assignment/copy helper for the per-model scalar converter
        "180088949", // model constructor callsite that installs the converter
        "180010740", // key concatenation helper
        "180010540", // key suffix/helper
        "180065d50"  // typed object child/value accessor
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
