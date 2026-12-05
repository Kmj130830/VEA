// Focused Ghidra static report for VDM voicebank/database metadata and model paths.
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
import java.util.ArrayDeque;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.regex.Pattern;

public class ExportVdmAnalysis extends GhidraScript {
    private static final int MAX_FUNCTIONS = 180;
    private static final int MAX_DEPTH = 2;
    private static final Pattern TARGET = Pattern.compile(
        "(CreateDatabaseManager|HasDatabaseManager|VDM_.*|VIS_VDM_.*)"
    );

    private static final class Work {
        final Function function;
        final int depth;
        Work(Function f, int d) { function = f; depth = d; }
    }

    @Override
    public void run() throws Exception {
        String[] args = getScriptArgs();
        if (args.length < 1) throw new IllegalArgumentException("Usage: ExportVdmAnalysis.java <output.md>");
        File output = new File(args[0]);
        if (output.getParentFile() != null) output.getParentFile().mkdirs();

        LinkedHashMap<Address, Function> selected = new LinkedHashMap<>();
        ArrayDeque<Work> queue = new ArrayDeque<>();
        try (PrintWriter out = new PrintWriter(Files.newBufferedWriter(output.toPath(), StandardCharsets.UTF_8))) {
            out.println("# VDM.dll voicebank/database static analysis");
            out.println();
            out.println("> Static analysis only. No target binary was executed. Export names are used as the primary semantic evidence.");
            out.println();
            out.println("- Program: `" + currentProgram.getName() + "`");
            out.println("- Architecture: `" + currentProgram.getLanguage().getLanguageID().getIdAsString() + "`");
            out.println("- Compiler: `" + currentProgram.getCompilerSpec().getCompilerSpecID().getIdAsString() + "`");
            out.println("- Image base: `" + currentProgram.getImageBase() + "`");
            out.println();
            out.println("## Focused VoiceBank, manifest parser, and version-registry seeds");
            out.println();
            long[] metadataSeeds = { 0x1800dd570L, 0x1800dfa70L, 0x180006ec0L, 0x180005b20L, 0x180007de0L, 0x1800d9640L, 0x1800d78d0L, 0x1800d9340L, 0x1800dac00L, 0x1800e4140L, 0x1800e58a0L, 0x1800e5370L };
            for (long rawSeed : metadataSeeds) {
                monitor.checkCancelled();
                Address seedAddress = toAddr(Long.toHexString(rawSeed));
                Function seed = currentProgram.getFunctionManager().getFunctionAt(seedAddress);
                if (seed == null) {
                    seed = currentProgram.getFunctionManager().getFunctionContaining(seedAddress);
                }
                if (seed == null) {
                    out.println("- No function recovered at `" + seedAddress + "`.");
                    continue;
                }
                selected.put(seed.getEntryPoint(), seed);
                queue.add(new Work(seed, 0));
                out.println("- Seed: `" + seed.getName() + "` at `" + seed.getEntryPoint() +
                    "` / offset `" + seedAddress + "` / prototype `" +
                    seed.getReturnType().getDisplayName() + " " + seed.getName() +
                    "(" + parameters(seed) + ")`");
                ReferenceIterator references = currentProgram.getReferenceManager()
                    .getReferencesTo(seed.getEntryPoint());
                int callerCount = 0;
                while (references.hasNext() && callerCount < 80) {
                    Reference reference = references.next();
                    if (!reference.getReferenceType().isCall()) continue;
                    Function caller = currentProgram.getFunctionManager()
                        .getFunctionContaining(reference.getFromAddress());
                    out.println("  - Call reference `" + reference.getFromAddress() + "`" +
                        (caller == null ? "" : " in `" + caller.getName() + "` at `" +
                            caller.getEntryPoint() + "`"));
                    callerCount++;
                }
                if (callerCount == 0) out.println("  - No direct call xrefs recovered.");
            }
            out.println();

            dumpMetadataStringXrefs(out, new String[] {
                ".vmanifest",
                "vocaloid/7/voice-bank-manifest.v1",
                "BankName",
                "Version",
                "Languages",
                "DefaultStyleID",
                "Major",
                "Minor",
                "Revision"
            });
            // VoiceBank slot +0x100 is index 32, so include at least 33 entries.
            dumpRttiClassVtables(out, new String[] {
                ".?AVDatabaseManager",
                ".?AVVoiceBank"
            }, 40);
            dumpImportedApiCallers(out, new String[] {
                "RegSetValueExW",
                "RegCreateKeyExW",
                "RegOpenKeyExW",
                "RegQueryValueExW"
            }, 30);
            out.println("## Database / voicebank exports");
            out.println();
            out.println("| Export | Address | Recovered prototype |");
            out.println("|---|---:|---|");

            SymbolIterator symbols = currentProgram.getSymbolTable().getAllSymbols(true);
            int matched = 0;
            while (symbols.hasNext()) {
                monitor.checkCancelled();
                Symbol symbol = symbols.next();
                if (!TARGET.matcher(symbol.getName()).matches()) continue;
                matched++;
                Function f = currentProgram.getFunctionManager().getFunctionAt(symbol.getAddress());
                if (f == null) f = currentProgram.getFunctionManager().getFunctionContaining(symbol.getAddress());
                if (f == null) {
                    out.printf("| `%s` | `%s` | function not recovered |%n", symbol.getName(), symbol.getAddress());
                    continue;
                }
                selected.put(f.getEntryPoint(), f);
                queue.add(new Work(f, 0));
                out.printf("| `%s` | `%s` | `%s %s(%s)` |%n",
                    symbol.getName(), symbol.getAddress(), f.getReturnType().getDisplayName(),
                    f.getName(), parameters(f));
            }
            out.println();
            out.println("Matched exports: " + matched);
            out.println("Recovered seed functions: " + selected.size());
            out.println();

            while (!queue.isEmpty() && selected.size() < MAX_FUNCTIONS) {
                monitor.checkCancelled();
                Work w = queue.removeFirst();
                if (w.depth >= MAX_DEPTH) continue;
                InstructionIterator it = currentProgram.getListing().getInstructions(w.function.getBody(), true);
                while (it.hasNext() && selected.size() < MAX_FUNCTIONS) {
                    Instruction ins = it.next();
                    for (Reference ref : ins.getReferencesFrom()) {
                        if (!ref.getReferenceType().isCall()) continue;
                        Function callee = currentProgram.getFunctionManager().getFunctionAt(ref.getToAddress());
                        if (callee == null) callee = currentProgram.getFunctionManager().getFunctionContaining(ref.getToAddress());
                        if (callee != null && !selected.containsKey(callee.getEntryPoint())) {
                            selected.put(callee.getEntryPoint(), callee);
                            queue.addLast(new Work(callee, w.depth + 1));
                        }
                    }
                }
            }

            out.println("## Export decompilation and bounded call closure");
            out.println();
            out.println("- Selected functions: " + selected.size());
            out.println("- Maximum call depth: " + MAX_DEPTH);
            out.println();
            DecompInterface decompiler = new DecompInterface();
            decompiler.setOptions(new DecompileOptions());
            decompiler.openProgram(currentProgram);
            try {
                int index = 0;
                for (Function f : selected.values()) {
                    monitor.checkCancelled();
                    index++;
                    out.println("### " + index + ". `" + f.getName() + "` at `" + f.getEntryPoint() + "`");
                    out.println();
                    out.println("- Prototype: `" + f.getReturnType().getDisplayName() + " " + f.getName() + "(" + parameters(f) + ")`");
                    out.println("- Body bytes: " + f.getBody().getNumAddresses());
                    DecompileResults result = decompiler.decompileFunction(f, 20, monitor);
                    if (result != null && result.decompileCompleted() && result.getDecompiledFunction() != null) {
                        out.println();
                        out.println("```c");
                        out.println(result.getDecompiledFunction().getC());
                        out.println("```");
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
        println("VDM report written: " + output.getAbsolutePath());
    }

    private void dumpRttiClassVtables(PrintWriter out, String[] decoratedPrefixes,
            int maxSlots) throws Exception {
        out.println("## RTTI class vtable recovery for DatabaseManager and VoiceBank");
        out.println();
        long imageBase = currentProgram.getImageBase().getOffset();
        for (String decoratedPrefix : decoratedPrefixes) {
            monitor.checkCancelled();
            out.println("### RTTI prefix " + decoratedPrefix);
            out.println();
            byte[] prefixBytes = decoratedPrefix.getBytes(StandardCharsets.US_ASCII);
            Address search = currentProgram.getMinAddress();
            LinkedHashMap<Address, Address> vftableToCol = new LinkedHashMap<>();
            int typeNameCount = 0;
            while (search.compareTo(currentProgram.getMaxAddress()) <= 0) {
                monitor.checkCancelled();
                Address nameAddress = currentProgram.getMemory().findBytes(
                    search, currentProgram.getMaxAddress(), prefixBytes, null, true, monitor);
                if (nameAddress == null) break;
                typeNameCount++;
                search = nameAddress.add(1L);
                if (nameAddress.getOffset() < 0x10L) continue;
                Address typeDescriptor = nameAddress.subtract(0x10L);
                long typeDescriptorRva = typeDescriptor.getOffset() - imageBase;
                out.println("- Decorated name at " + nameAddress + ": " +
                    readAsciiCString(nameAddress, 512));
                out.println("  - Candidate TypeDescriptor: " + typeDescriptor);

                LinkedHashSet<Address> locators = new LinkedHashSet<>();
                for (ghidra.program.model.mem.MemoryBlock block :
                        currentProgram.getMemory().getBlocks()) {
                    if (!block.isInitialized() || block.isExecute()) continue;
                    Address cursor = block.getStart();
                    while (cursor.add(0x18L).compareTo(block.getEnd()) <= 0) {
                        monitor.checkCancelled();
                        if (currentProgram.getMemory().getInt(cursor) == 1 &&
                            Integer.toUnsignedLong(currentProgram.getMemory().getInt(cursor.add(0x0cL))) == typeDescriptorRva &&
                            Integer.toUnsignedLong(currentProgram.getMemory().getInt(cursor.add(0x14L))) == cursor.getOffset() - imageBase) {
                            locators.add(cursor);
                        }
                        cursor = cursor.add(4L);
                    }
                }
                out.println("  - Matching COLs: " + locators.size());
                for (Address locator : locators) {
                    int objectOffset = currentProgram.getMemory().getInt(locator.add(4L));
                    out.println("  - COL " + locator + " objectOffset=0x" +
                        Integer.toHexString(objectOffset));
                    for (ghidra.program.model.mem.MemoryBlock block :
                            currentProgram.getMemory().getBlocks()) {
                        if (!block.isInitialized() || block.isExecute()) continue;
                        Address cursor = block.getStart();
                        while (cursor.add(8L).compareTo(block.getEnd()) <= 0) {
                            monitor.checkCancelled();
                            if (currentProgram.getMemory().getLong(cursor) == locator.getOffset()) {
                                vftableToCol.put(cursor.add(8L), locator);
                            }
                            cursor = cursor.add(8L);
                        }
                    }
                }
            }
            out.println("- Matching decorated-name strings: " + typeNameCount);
            out.println("- Vftables recovered: " + vftableToCol.size());
            for (Map.Entry<Address, Address> entry : vftableToCol.entrySet()) {
                monitor.checkCancelled();
                Address vtable = entry.getKey();
                out.println();
                out.println("#### Vftable " + vtable + " (COL " + entry.getValue() + ")");
                out.println();
                out.println("| Slot | Offset | Target | Function | Prototype |");
                out.println("|---:|---:|---:|---|---|");
                for (int slot = 0; slot < maxSlots; slot++) {
                    Address slotAddress = vtable.add((long)slot * 8L);
                    if (!currentProgram.getMemory().contains(slotAddress) ||
                        !currentProgram.getMemory().contains(slotAddress.add(7L))) break;
                    Address target = toAddr(Long.toHexString(
                        currentProgram.getMemory().getLong(slotAddress)));
                    Function function = currentProgram.getFunctionManager().getFunctionAt(target);
                    if (function == null) {
                        function = currentProgram.getFunctionManager().getFunctionContaining(target);
                    }
                    out.printf("| %d | +0x%x | %s | %s | %s |%n",
                        slot, slot * 8, target,
                        function == null ? "<unresolved>" : escape(function.getName()),
                        function == null ? "-" : escape(prototype(function)));
                }
            }
            out.println();
        }
    }

    private void dumpImportedApiCallers(PrintWriter out, String[] apiNames,
            int maxCallers) throws Exception {
        out.println("## Registry API caller inventory");
        out.println();
        DecompInterface decompiler = new DecompInterface();
        decompiler.setOptions(new DecompileOptions());
        decompiler.openProgram(currentProgram);
        try {
            for (String apiName : apiNames) {
                monitor.checkCancelled();
                out.println("### " + apiName);
                out.println();
                SymbolIterator symbols = currentProgram.getSymbolTable().getAllSymbols(true);
                LinkedHashMap<Address, Function> callers = new LinkedHashMap<>();
                int symbolMatches = 0;
                while (symbols.hasNext()) {
                    Symbol symbol = symbols.next();
                    if (!symbol.getName().contains(apiName)) continue;
                    symbolMatches++;
                    Function target = currentProgram.getFunctionManager().getFunctionAt(symbol.getAddress());
                    if (target == null) target = currentProgram.getFunctionManager()
                        .getFunctionContaining(symbol.getAddress());
                    if (target == null) continue;
                    ReferenceIterator references = currentProgram.getReferenceManager()
                        .getReferencesTo(target.getEntryPoint());
                    while (references.hasNext()) {
                        monitor.checkCancelled();
                        Reference reference = references.next();
                        if (!reference.getReferenceType().isCall()) continue;
                        Function caller = currentProgram.getFunctionManager()
                            .getFunctionContaining(reference.getFromAddress());
                        if (caller != null && callers.size() < maxCallers) {
                            callers.put(caller.getEntryPoint(), caller);
                        }
                    }
                }
                out.println("- Matching import symbols: " + symbolMatches);
                out.println("- Direct caller functions retained: " + callers.size());
                out.println();
                for (Function caller : callers.values()) {
                    monitor.checkCancelled();
                    out.println("#### " + caller.getName() + " at " + caller.getEntryPoint());
                    out.println("- Prototype: " + prototype(caller));
                    DecompileResults result = decompiler.decompileFunction(caller, 30, monitor);
                    if (result != null && result.decompileCompleted() &&
                        result.getDecompiledFunction() != null) {
                        out.println("~~~c");
                        out.println(result.getDecompiledFunction().getC());
                        out.println("~~~");
                    } else {
                        out.println("- Decompilation unavailable: " +
                            (result == null ? "no result" : result.getErrorMessage()));
                    }
                    out.println();
                }
            }
        } finally {
            decompiler.dispose();
        }
    }

    private String readAsciiCString(Address address, int maxBytes) throws Exception {
        StringBuilder builder = new StringBuilder();
        for (int i = 0; i < maxBytes; i++) {
            byte value = currentProgram.getMemory().getByte(address.add(i));
            if (value == 0) break;
            builder.append((char)(value & 0xff));
        }
        return builder.toString();
    }

    private void dumpMetadataStringXrefs(PrintWriter out, String[] values)
            throws Exception {
        out.println("## UTF-16 metadata string references");
        out.println();
        DecompInterface decompiler = new DecompInterface();
        decompiler.setOptions(new DecompileOptions());
        decompiler.openProgram(currentProgram);
        try {
            for (String value : values) {
                monitor.checkCancelled();
                byte[] encoded = value.getBytes(StandardCharsets.UTF_16LE);
                Address stringAddress = currentProgram.getMemory().findBytes(
                    currentProgram.getMinAddress(), currentProgram.getMaxAddress(),
                    encoded, null, true, monitor);
                out.println("### " + value);
                out.println();
                if (stringAddress == null) {
                    out.println("- UTF-16 string not found.");
                    out.println();
                    continue;
                }
                out.println("- Address: " + stringAddress);
                ReferenceIterator references =
                    currentProgram.getReferenceManager().getReferencesTo(stringAddress);
                LinkedHashMap<Address, Function> callers = new LinkedHashMap<>();
                int count = 0;
                while (references.hasNext() && count < 120) {
                    monitor.checkCancelled();
                    Reference reference = references.next();
                    Address source = reference.getFromAddress();
                    Function caller = currentProgram.getFunctionManager()
                        .getFunctionContaining(source);
                    Instruction instruction = currentProgram.getListing().getInstructionAt(source);
                    out.println("- Xref " + source + " [" + reference.getReferenceType() + "]" +
                        (caller == null ? "" : " in " + caller.getName() + " at " +
                            caller.getEntryPoint()) +
                        (instruction == null ? "" : " / " + instruction.toString()));
                    if (caller != null) callers.put(caller.getEntryPoint(), caller);
                    count++;
                }
                if (count == 0) out.println("- No direct data references recovered.");
                out.println("- Direct references recorded: " + count);
                out.println();
                int decompiled = 0;
                for (Function caller : callers.values()) {
                    if (decompiled >= 8) break;
                    monitor.checkCancelled();
                    out.println("#### Caller " + caller.getName() + " at " +
                        caller.getEntryPoint());
                    out.println();
                    DecompileResults result = decompiler.decompileFunction(caller, 30, monitor);
                    if (result != null && result.decompileCompleted() &&
                        result.getDecompiledFunction() != null) {
                        out.println("~~~c");
                        out.println(result.getDecompiledFunction().getC());
                        out.println("~~~");
                    } else {
                        out.println("- Decompilation unavailable: " +
                            (result == null ? "no result" : result.getErrorMessage()));
                    }
                    out.println();
                    decompiled++;
                }
            }
        } finally {
            decompiler.dispose();
        }
    }

    private String prototype(Function f) {
        return f.getReturnType().getDisplayName() + " " + f.getName() +
            "(" + parameters(f) + ")";
    }

    private String escape(String value) {
        return value.replace("|", "\\|").replace("\n", " ");
    }

    private String parameters(Function f) {
        StringBuilder b = new StringBuilder();
        ghidra.program.model.listing.Parameter[] ps = f.getParameters();
        for (int i = 0; i < ps.length; i++) {
            if (i > 0) b.append(", ");
            b.append(ps[i].getDataType().getDisplayName()).append(" ").append(ps[i].getName());
        }
        if (f.hasVarArgs()) {
            if (b.length() > 0) b.append(", ");
            b.append("...");
        }
        return b.toString();
    }
}
