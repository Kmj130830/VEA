// Focused Ghidra static report for the VOCALOID7 VSM sequence/render boundary.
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
import ghidra.program.model.symbol.SymbolType;
import java.io.File;
import java.io.PrintWriter;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayDeque;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.regex.Pattern;

public class ExportVsmAnalysis extends GhidraScript {
    private final Map<Address, Boolean> stackFrameRbpCache = new HashMap<>();
    private final Map<Address, Long> stackFrameRspAllocationCache = new HashMap<>();
    private static final int MAX_FUNCTIONS = 240;
    private static final int MAX_DEPTH = 3;
    private static final Pattern TARGET = Pattern.compile(
        "VIS_VSM_(WVSMModuleIF_createManager|" +
        "WIVSMSequenceManager_(createSequence|setDatabaseManager|setDSEManager|setYvs|phonemeService)|" +
        "WIVSMSequence_(startAsyncRendering|stopAsyncRendering|createPartialRenderer|destroyPartialRenderer|" +
        "addRendererObserver|removeRendererObserver|isFinishedRendering|setSamplingRate|samplingRate)|" +
        "WIVSMMidiPart_(render|renderPartiallyAsync|hasValidRenderedWave|hasValidRenderedScore)|" +
        "WIVSMAudioBuffer_(create|samples|numSamples|addRef|release)|" +
        "WIVSMAudioBufferList_(audioBuffer|numAudioBuffers|numSamples|addRef|release|thumbWithRange)|" +
        "RendererObserver_(create|destroy|setContext)|" +
        "PhonemeService_(setLyricsAndPhonemesByLangID|setPhonemesByLangID|setG2PAManager))"
    );

    private static final class Work {
        final Function function;
        final int depth;
        Work(Function f, int d) { function = f; depth = d; }
    }

    @Override
    public void run() throws Exception {
        String[] args = getScriptArgs();
        if (args.length < 1) throw new IllegalArgumentException("Usage: ExportVsmAnalysis.java <output.md>");
        File outFile = new File(args[0]);
        if (outFile.getParentFile() != null) outFile.getParentFile().mkdirs();

        LinkedHashMap<Address, Function> selected = new LinkedHashMap<>();
        ArrayDeque<Work> queue = new ArrayDeque<>();

        // Prioritize the owner factory and S5API loader chain before the
        // broad export/vtable reference scan consumes the bounded function
        // budget. These functions determine the owner identity that contains
        // the +0x150 export table and +0x238 module handle.
        String[] priorityOwnerLifecycleSeeds = {
            "180031800", "180039a80", "18003b8a0", "18003b6a0",
            "18003b380", "180086750", "180031a60",
            // Region-render callback chain that creates the S5API block handle.
            "180081310", "180082380", "180082b80", "18009e3c0", "18009fef0"
        };
        for (String seedHex : priorityOwnerLifecycleSeeds) {
            Address seedAddress = toAddr(seedHex);
            Function seed = currentProgram.getFunctionManager().getFunctionAt(seedAddress);
            if (seed == null) {
                seed = currentProgram.getFunctionManager().getFunctionContaining(seedAddress);
            }
            if (seed != null && !selected.containsKey(seed.getEntryPoint())) {
                selected.put(seed.getEntryPoint(), seed);
                queue.addLast(new Work(seed, 0));
            }
        }

        try (PrintWriter out = new PrintWriter(Files.newBufferedWriter(outFile.toPath(), StandardCharsets.UTF_8))) {
            out.println("# VSM.dll focused static analysis");
            out.println();
            out.println("> Static analysis only. No target DLL code was executed.");
            out.println();
            out.println("- Program: `" + currentProgram.getName() + "`");
            out.println("- Architecture: `" + currentProgram.getLanguage().getLanguageID().getIdAsString() + "`");
            out.println("- Compiler: `" + currentProgram.getCompilerSpec().getCompilerSpecID().getIdAsString() + "`");
            out.println("- Image base: `" + currentProgram.getImageBase() + "`");
            out.println("- Pointer size: " + currentProgram.getDefaultPointerSize());
            out.println();
            out.println("## Renderer/G2P entry points");
            out.println();
            out.println("| Export | Address | Symbol type | Prototype |");
            out.println("|---|---:|---|---|");

            SymbolIterator symbols = currentProgram.getSymbolTable().getAllSymbols(true);
            while (symbols.hasNext()) {
                monitor.checkCancelled();
                Symbol symbol = symbols.next();
                if (!TARGET.matcher(symbol.getName()).matches()) continue;
                Function f = currentProgram.getFunctionManager().getFunctionAt(symbol.getAddress());
                if (f == null) f = currentProgram.getFunctionManager().getFunctionContaining(symbol.getAddress());
                if (f == null) {
                    out.printf("| `%s` | `%s` | %s | function not recovered |%n",
                        symbol.getName(), symbol.getAddress(), symbol.getSymbolType());
                    continue;
                }
                selected.put(f.getEntryPoint(), f);
                queue.add(new Work(f, 0));
                out.printf("| `%s` | `%s` | %s | `%s %s(%s)` |%n",
                    symbol.getName(), symbol.getAddress(), symbol.getSymbolType(),
                    f.getReturnType().getDisplayName(), f.getName(), parameters(f));
            }
            out.println();
            out.println("Seed count: " + selected.size());
            out.println();

            out.println("## Dynamic module-loading references");
            out.println();
            out.println("References to LoadLibrary / GetProcAddress imports are traced to their containing caller functions. Their decompilation can reveal module names, symbol names, and late-bound API boundaries.");
            out.println();
            out.println("| Imported API | Import address | Caller | Caller address |");
            out.println("|---|---:|---|---:|");
            String[] imports = {"LoadLibraryExW", "LoadLibraryW", "LoadLibraryA", "GetProcAddress"};
            for (String importName : imports) {
                SymbolIterator imported = currentProgram.getSymbolTable().getAllSymbols(true);
                while (imported.hasNext()) {
                    Symbol symbol = imported.next();
                    if (!symbol.getName().equalsIgnoreCase(importName)) continue;
                    ReferenceIterator refs = currentProgram.getReferenceManager().getReferencesTo(symbol.getAddress());
                    while (refs.hasNext()) {
                        monitor.checkCancelled();
                        Reference ref = refs.next();
                        Function caller = currentProgram.getFunctionManager().getFunctionContaining(ref.getFromAddress());
                        if (caller == null) continue;
                        if (!selected.containsKey(caller.getEntryPoint()) && selected.size() < MAX_FUNCTIONS) {
                            selected.put(caller.getEntryPoint(), caller);
                            queue.add(new Work(caller, 0));
                        }
                        out.printf("| `%s` | `%s` | `%s` | `%s` |%n",
                            importName, symbol.getAddress(), caller.getName(), caller.getEntryPoint());
                    }
                }
            }
            out.println();

            out.println("## Direct callers of the S5API module and function-table initializers");
            out.println();
            out.println("| Target | Caller | Caller entry | Reference site |");
            out.println("|---|---|---:|---:|");
            String[][] loaderTargets = {
                {"18003b380", "S5API module loader"},
            {"180086750", "S5API export-table resolver"},
                {"180086750", "S5API export-table resolver"},
                {"18003b8a0", "VOCALOID7 model-path initializer"},
                {"18003b6a0", "VSM cache-path initializer"}
            };
            int loaderCallerCount = 0;
            for (String[] target : loaderTargets) {
                Address targetAddress = toAddr(target[0]);
                Function targetFunction = currentProgram.getFunctionManager().getFunctionAt(targetAddress);
                if (targetFunction == null) {
                    targetFunction = currentProgram.getFunctionManager().getFunctionContaining(targetAddress);
                }
                ReferenceIterator refs = currentProgram.getReferenceManager().getReferencesTo(targetAddress);
                while (refs.hasNext()) {
                    monitor.checkCancelled();
                    Reference ref = refs.next();
                    if (!ref.getReferenceType().isCall()) continue;
                    Function caller = currentProgram.getFunctionManager().getFunctionContaining(ref.getFromAddress());
                    if (caller == null) continue;
                    loaderCallerCount++;
                    if (!selected.containsKey(caller.getEntryPoint()) && selected.size() < MAX_FUNCTIONS) {
                        selected.put(caller.getEntryPoint(), caller);
                        queue.addLast(new Work(caller, 0));
                    }
                    out.printf("| %s at %s | %s | %s | %s |%n",
                        target[1], targetAddress, caller.getName(), caller.getEntryPoint(), ref.getFromAddress());
                }
            }
            if (loaderCallerCount == 0) {
                out.println("| - | no direct call references recovered | - | - |");
            }
            out.println();

            // The S5API export table is resolved into owner +0x150; all 28
            // exports are scanned using table-relative offsets derived from
            // the same resolver-order mapping used by the owner-offset scans.
            // A call is classified as a resolved-table call only when this
            // pass tracks LEA reg,[owner+0x150] and then CALL [reg+slot], or
            // MOV reg,[trackedTable+slot] followed by CALL reg. This is a
            // deliberately narrow, positive-provenance test. Direct
            // owner-relative calls and more complex register transformations
            // are not yet covered, so an empty result is not proof of no use.
            out.println("## Calls through the resolved S5API function-table base");
            out.println();
            out.println("| Export | Slot | Table offset | Caller | Entry | Site | Register provenance | Instruction |");
            out.println("|---|---:|---:|---|---:|---:|---|---|");
            // Exact resolver order and owner-relative offsets from FUN_180086750.
            // The table base is owner +0x150, so derive every table-relative
            // displacement from this single 28-entry source of truth.
            String[][] s5ApiOwnerSlots = {
                {"Func_4cd84bb7", "1", "158"},
                {"Func_7b0b2f07", "2", "160"},
                {"Func_ab21a6d2", "3", "168"},
                {"Func_9cbce37f", "4", "170"},
                {"Func_cfc85a30", "5", "178"},
                {"Func_5fd62874", "6", "180"},
                {"Func_68617beb", "7", "188"},
                {"Func_95d13855", "8", "190"},
                {"Func_efe389ac", "9", "198"},
                {"Func_417eec3e", "10", "1a0"},
                {"Func_236a1ecf", "11", "1a8"},
                {"Func_95031259", "12", "1b0"},
                {"Func_52f85f15", "13", "1b8"},
                {"Func_2db29822", "14", "1c0"},
                {"Func_47a12a73", "15", "1c8"},
                {"Func_34c88d60", "16", "1d0"},
                {"Func_b8d5dd29", "17", "1d8"},
                {"Func_e7f8fafc", "18", "1e0"},
                {"Func_2c6cd280", "19", "1e8"},
                {"Func_b2d96da8", "20", "1f0"},
                {"Func_133d38ab", "21", "1f8"},
                {"Func_6b47c126", "22", "200"},
                {"Func_0425ac3f", "23", "208"},
                {"Func_a5e8ddbb", "24", "210"},
                {"Func_92864e29", "25", "218"},
                {"Func_0ecc5890", "26", "220"},
                {"Func_2c8b9800", "27", "228"},
                {"Func_2b8131bb", "28", "230"}
            };
            String[][] tableRelativeSlots = new String[s5ApiOwnerSlots.length][3];
            for (int slotIndex = 0; slotIndex < s5ApiOwnerSlots.length; slotIndex++) {
                tableRelativeSlots[slotIndex][0] = s5ApiOwnerSlots[slotIndex][0];
                tableRelativeSlots[slotIndex][1] = s5ApiOwnerSlots[slotIndex][1];
                long ownerOffset = Long.parseLong(s5ApiOwnerSlots[slotIndex][2], 16);
                tableRelativeSlots[slotIndex][2] = Long.toHexString(ownerOffset - 0x150L);
            }
            java.util.Map<String, String> tableBaseRegisters = new java.util.HashMap<>();
            java.util.Map<String, String> loadedExportRegisters = new java.util.HashMap<>();
            Function currentScanFunction = null;
            int resolvedTableCallCount = 0;
            InstructionIterator tableCallInstructions =
                currentProgram.getListing().getInstructions(
                    currentProgram.getMemory().getAllInitializedAddressSet(), true);
            while (tableCallInstructions.hasNext()) {
                monitor.checkCancelled();
                Instruction instruction = tableCallInstructions.next();
                Function containing = currentProgram.getFunctionManager()
                    .getFunctionContaining(instruction.getAddress());
                if (containing != currentScanFunction) {
                    currentScanFunction = containing;
                    tableBaseRegisters.clear();
                    loadedExportRegisters.clear();
                }
                String mnemonic = instruction.getMnemonicString().toUpperCase();
                Object[] destinationObjects = instruction.getNumOperands() > 0
                    ? instruction.getOpObjects(0) : new Object[0];
                String destinationRegister = null;
                for (Object object : destinationObjects) {
                    if (object instanceof ghidra.program.model.lang.Register) {
                        destinationRegister =
                            ((ghidra.program.model.lang.Register)object).getName();
                        break;
                    }
                }

                String slotName = null;
                String slotIndex = null;
                String slotOffset = null;
                String provenance = null;

                if (instruction.getFlowType().isCall()) {
                    // Direct memory-indirect CALL [tableBase + slotOffset].
                    for (int operand = 0; operand < instruction.getNumOperands(); operand++) {
                        boolean hasBase = false;
                        String baseRegister = null;
                        long displacement = -1L;
                        for (Object object : instruction.getOpObjects(operand)) {
                            if (object instanceof ghidra.program.model.lang.Register) {
                                baseRegister =
                                    ((ghidra.program.model.lang.Register)object).getName();
                                hasBase = tableBaseRegisters.containsKey(baseRegister);
                            } else if (object instanceof ghidra.program.model.scalar.Scalar) {
                                long value =
                                    ((ghidra.program.model.scalar.Scalar)object).getUnsignedValue();
                                for (String[] slot : tableRelativeSlots) {
                                    if (value == Long.parseLong(slot[2], 16)) {
                                        displacement = value;
                                        slotName = slot[0];
                                        slotIndex = slot[1];
                                        slotOffset = slot[2];
                                        break;
                                    }
                                }
                            }
                        }
                        if (hasBase && displacement >= 0) {
                            provenance = "LEA table base in " + baseRegister;
                            break;
                        }
                        slotName = null;
                        slotIndex = null;
                        slotOffset = null;
                    }

                    // Register-indirect CALL reg after MOV reg,[table+slot].
                    if (slotName == null && instruction.getNumOperands() > 0) {
                        for (Object object : instruction.getOpObjects(0)) {
                            if (object instanceof ghidra.program.model.lang.Register) {
                                String register =
                                    ((ghidra.program.model.lang.Register)object).getName();
                                String loaded = loadedExportRegisters.get(register);
                                if (loaded != null) {
                                    for (String[] slot : tableRelativeSlots) {
                                        if (slot[0].equals(loaded)) {
                                            slotName = slot[0];
                                            slotIndex = slot[1];
                                            slotOffset = slot[2];
                                            provenance = "loaded export pointer in " + register;
                                            break;
                                        }
                                    }
                                }
                            }
                        }
                    }

                    if (slotName != null && containing != null) {
                        resolvedTableCallCount++;
                        if (!selected.containsKey(containing.getEntryPoint()) &&
                            selected.size() < MAX_FUNCTIONS) {
                            selected.put(containing.getEntryPoint(), containing);
                            queue.addLast(new Work(containing, 0));
                        }
                        out.printf("| `%s` | %s | 0x%s | `%s` | `%s` | `%s` | %s | `%s` |%n",
                            slotName, slotIndex, slotOffset, containing.getName(),
                            containing.getEntryPoint(), instruction.getAddress(),
                            provenance, instruction.toString());
                    }
                }

                // Track a simple LEA owner+0x150 -> table-base provenance.
                if ("LEA".equals(mnemonic) && destinationRegister != null) {
                    String base = null;
                    long displacement = -1L;
                    for (int operand = 1; operand < instruction.getNumOperands(); operand++) {
                        for (Object object : instruction.getOpObjects(operand)) {
                            if (object instanceof ghidra.program.model.lang.Register) {
                                base = ((ghidra.program.model.lang.Register)object).getName();
                            } else if (object instanceof ghidra.program.model.scalar.Scalar) {
                                long value = ((ghidra.program.model.scalar.Scalar)object).getUnsignedValue();
                                if (value == 0x150L) displacement = value;
                            }
                        }
                    }
                    if (base != null && displacement == 0x150L) {
                        tableBaseRegisters.put(destinationRegister,
                            "owner " + base + " + 0x150");
                    } else {
                        tableBaseRegisters.remove(destinationRegister);
                    }
                    loadedExportRegisters.remove(destinationRegister);
                } else if ("MOV".equals(mnemonic) && destinationRegister != null) {
                    String propagatedBase = null;
                    String propagatedExport = null;
                    for (int operand = 1; operand < instruction.getNumOperands(); operand++) {
                        for (Object object : instruction.getOpObjects(operand)) {
                            if (object instanceof ghidra.program.model.lang.Register) {
                                String source = ((ghidra.program.model.lang.Register)object).getName();
                                propagatedBase = tableBaseRegisters.get(source);
                                propagatedExport = loadedExportRegisters.get(source);
                            } else if (object instanceof ghidra.program.model.scalar.Scalar) {
                                long value = ((ghidra.program.model.scalar.Scalar)object).getUnsignedValue();
                                if (propagatedBase != null && value == 0x150L) {
                                    propagatedBase = null;
                                }
                            }
                        }
                    }
                    tableBaseRegisters.remove(destinationRegister);
                    loadedExportRegisters.remove(destinationRegister);
                    if (propagatedBase != null) {
                        tableBaseRegisters.put(destinationRegister, propagatedBase);
                    } else if (propagatedExport != null) {
                        loadedExportRegisters.put(destinationRegister, propagatedExport);
                    } else {
                        // MOV reg,[tableBase + slot*8] loads the API function pointer.
                        for (int operand = 1; operand < instruction.getNumOperands(); operand++) {
                            boolean hasTableBase = false;
                            long displacement = -1L;
                            for (Object object : instruction.getOpObjects(operand)) {
                                if (object instanceof ghidra.program.model.lang.Register) {
                                    String source = ((ghidra.program.model.lang.Register)object).getName();
                                    hasTableBase = tableBaseRegisters.containsKey(source);
                                } else if (object instanceof ghidra.program.model.scalar.Scalar) {
                                    displacement = ((ghidra.program.model.scalar.Scalar)object).getUnsignedValue();
                                }
                            }
                            if (hasTableBase) {
                                for (String[] slot : tableRelativeSlots) {
                                    if (displacement == Long.parseLong(slot[2],16)) {
                                        loadedExportRegisters.put(destinationRegister,slot[0]);
                                    }
                                }
                            }
                        }
                    }
                } else if (destinationRegister != null &&
                    !"CMP".equals(mnemonic) && !"TEST".equals(mnemonic) &&
                    !"PUSH".equals(mnemonic) && !"NOP".equals(mnemonic)) {
                    tableBaseRegisters.remove(destinationRegister);
                    loadedExportRegisters.remove(destinationRegister);
                }
            }
            if (resolvedTableCallCount == 0) {
                out.println("| - | - | - | no calls proven through a LEA-derived S5API table base | - | - | - | - |");
            }
            out.println();

            // Follow the object returned from the VSM per-sequence
            // factory. FUN_180031800 calls FUN_180039a80, then runs the
            // model-path/cache initializers before retaining the object in
            // the manager. The S5API loader writes its handle and inline
            // function table into the owner at +0x238 and +0x150. These
            // functions are explicit seeds so their ownership/call chain is
            // not cut off by unrelated VSM vtable references.
            out.println("## S5API owner lifecycle and VSM sequence factory");
            out.println();
            out.println("| Function | Entry | Prototype |");
            out.println("|---|---:|---|");
            String[][] ownerLifecycleTargets = {
                {"180031800", "VSM sequence/resource factory"},
                {"180039a80", "per-sequence S5API owner constructor"},
                {"18003b8a0", "VOCALOID7 model-path initializer"},
                {"18003b6a0", "VSM cache-path initializer"},
                {"18003b380", "S5API.dll loader and export-table setup"},
                {"180086750", "S5API GetProcAddress table resolver"},
                {"180031a60", "sequence-owner collection growth helper"}
            };
            for (String[] target : ownerLifecycleTargets) {
                Address address = toAddr(target[0]);
                Function function = currentProgram.getFunctionManager().getFunctionAt(address);
                if (function == null) {
                    function = currentProgram.getFunctionManager().getFunctionContaining(address);
                }
                if (function == null) {
                    out.printf("| %s at %s | - | function not recovered |%n", target[1], address);
                    continue;
                }
                if (!selected.containsKey(function.getEntryPoint()) &&
                    selected.size() < MAX_FUNCTIONS) {
                    selected.put(function.getEntryPoint(), function);
                    queue.addLast(new Work(function, 0));
                }
                out.printf("| %s | %s | `%s %s(%s)` |%n",
                    target[1], function.getEntryPoint(),
                    function.getReturnType().getDisplayName(),
                    function.getName(), parameters(function));
            }
            out.println();

            out.println("| Target | Direct caller | Caller entry | Reference site |");
            out.println("|---|---|---:|---:|");
            int ownerCallerCount = 0;
            for (String[] target : ownerLifecycleTargets) {
                Address targetAddress = toAddr(target[0]);
                ReferenceIterator refs = currentProgram.getReferenceManager()
                    .getReferencesTo(targetAddress);
                while (refs.hasNext()) {
                    monitor.checkCancelled();
                    Reference reference = refs.next();
                    if (!reference.getReferenceType().isCall()) continue;
                    Function caller = currentProgram.getFunctionManager()
                        .getFunctionContaining(reference.getFromAddress());
                    if (caller == null) continue;
                    ownerCallerCount++;
                    if (!selected.containsKey(caller.getEntryPoint()) &&
                        selected.size() < MAX_FUNCTIONS) {
                        selected.put(caller.getEntryPoint(), caller);
                        queue.addLast(new Work(caller, 0));
                    }
                    out.printf("| %s | %s | %s | %s |%n",
                        targetAddress, caller.getName(), caller.getEntryPoint(),
                        reference.getFromAddress());
                }
            }
            if (ownerCallerCount == 0) {
                out.println("| - | no direct owner lifecycle callers recovered | - | - |");
            }
            out.println();

            out.println("## Owner lifecycle callsite instruction windows");
            out.println();
            out.println("Callsite windows preserve register and stack setup for the factory, model/cache initializers and loader. They are used to determine whether the function-table owner or the returned per-sequence object is carried into an S5API export call.");
            out.println();
            for (String[] target : ownerLifecycleTargets) {
                Address targetAddress = toAddr(target[0]);
                ReferenceIterator refs = currentProgram.getReferenceManager()
                    .getReferencesTo(targetAddress);
                while (refs.hasNext()) {
                    monitor.checkCancelled();
                    Reference reference = refs.next();
                    if (!reference.getReferenceType().isCall()) continue;
                    Function caller = currentProgram.getFunctionManager()
                        .getFunctionContaining(reference.getFromAddress());
                    if (caller == null) continue;
                    out.println("### " + caller.getName() + " at " + caller.getEntryPoint() +
                        " -> " + target[1] + " at " + targetAddress);
                    out.println();
                    InstructionIterator instructions = currentProgram.getListing()
                        .getInstructions(caller.getBody(), true);
                    ArrayDeque<Instruction> preceding = new ArrayDeque<>();
                    while (instructions.hasNext()) {
                        monitor.checkCancelled();
                        Instruction instruction = instructions.next();
                        if (instruction.getAddress().equals(reference.getFromAddress())) {
                            out.println("~~~asm");
                            for (Instruction prior : preceding) {
                                out.println(prior.getAddress() + "  " + prior.toString());
                            }
                            out.println(instruction.getAddress() + "  " + instruction.toString());
                            out.println("~~~");
                            out.println();
                            break;
                        }
                        preceding.addLast(instruction);
                        while (preceding.size() > 36) preceding.removeFirst();
                    }
                }
            }

            out.println();
            // FUN_18003b380 has no recovered direct call from the
            // sequence factory. Inspect data references and class/vtable
            // symbols too: the loader may be registered as a virtual method
            // or initialization callback on the SequenceManager owner.
            out.println("## All references to S5API owner loader and SequenceManager symbols");
            out.println();
            out.println("| Target | Reference type | From address | Containing function | Symbol at source |");
            out.println("|---|---|---:|---|---|");
            String[][] ownerReferenceTargets = {
                {"18003b380", "S5API loader and owner table initializer"},
                {"180039a80", "SequenceManager object constructor"},
                {"180031800", "sequence/resource factory"},
                {"18003b8a0", "VOCALOID7 path initializer"},
                {"18003b6a0", "VSM cache path initializer"}
            };
            int allOwnerReferenceCount = 0;
            for (String[] target : ownerReferenceTargets) {
                Address targetAddress = toAddr(target[0]);
                ReferenceIterator refs = currentProgram.getReferenceManager()
                    .getReferencesTo(targetAddress);
                while (refs.hasNext()) {
                    monitor.checkCancelled();
                    Reference reference = refs.next();
                    allOwnerReferenceCount++;
                    Function sourceFunction = currentProgram.getFunctionManager()
                        .getFunctionContaining(reference.getFromAddress());
                    if (sourceFunction != null &&
                        !selected.containsKey(sourceFunction.getEntryPoint()) &&
                        selected.size() < MAX_FUNCTIONS) {
                        selected.put(sourceFunction.getEntryPoint(), sourceFunction);
                        queue.addLast(new Work(sourceFunction, 0));
                    }
                    Symbol sourceSymbol = currentProgram.getSymbolTable()
                        .getPrimarySymbol(reference.getFromAddress());
                    out.printf("| %s at %s | %s | %s | %s | %s |%n",
                        target[1], targetAddress, reference.getReferenceType(),
                        reference.getFromAddress(),
                        sourceFunction == null ? "-" :
                            sourceFunction.getName() + " at " + sourceFunction.getEntryPoint(),
                        sourceSymbol == null ? "-" : sourceSymbol.getName());
                }
            }
            if (allOwnerReferenceCount == 0) {
                out.println("| - | - | - | no references recovered | - |");
            }
            out.println();

            out.println("### SequenceManager-related symbols");
            out.println();
            out.println("| Symbol | Address | Type |");
            out.println("|---|---:|---|");
            int sequenceManagerSymbolCount = 0;
            SymbolIterator sequenceManagerSymbols =
                currentProgram.getSymbolTable().getAllSymbols(true);
            while (sequenceManagerSymbols.hasNext()) {
                monitor.checkCancelled();
                Symbol symbol = sequenceManagerSymbols.next();
                if (!symbol.getName().toLowerCase().contains("sequencemanager")) continue;
                sequenceManagerSymbolCount++;
                out.printf("| `%s` | `%s` | %s |%n",
                    symbol.getName(), symbol.getAddress(), symbol.getSymbolType());
            }
            if (sequenceManagerSymbolCount == 0) {
                out.println("| - | - | no SequenceManager-labelled symbol recovered |");
            }
            out.println();

            // SequenceManager::vftable is installed by FUN_180039a80. Its
            // RTTI complete-object locator is stored immediately before the
            // first virtual slot. The VSM loader FUN_18003b380 is slot 24
            // (+0xC0). Enumerate this exact vtable and inspect only its methods
            // for accesses to the S5API function-table owner offsets. This
            // removes unrelated C++ vtables that coincidentally use +0x158,
            // +0x180 or +0x1A0.
            out.println("## SequenceManager vtable and matching owner-offset candidates");
            out.println();
            Address sequenceManagerVftable = toAddr("18035b358");
            Address sequenceManagerColAddress = sequenceManagerVftable.subtract(8);
            long sequenceManagerCol = currentProgram.getMemory().getLong(sequenceManagerColAddress);
            out.println("- Vftable: `" + sequenceManagerVftable + "`");
            out.println("- RTTI complete-object locator pointer at vftable - 8: `" +
                toAddr(Long.toHexString(sequenceManagerCol)) + "`");
            out.println("- Loader method: slot 24 at owner vtable offset +0xC0 (`FUN_18003b380`).");
            out.println();
            out.println("| Slot | Vtable offset | Target | Function |");
            out.println("|---:|---:|---:|---|");
            int sequenceManagerFunctionCount = 0;
            ArrayDeque<Function> sequenceManagerMethods = new ArrayDeque<>();
            // The next qword after slot 53 is the RTTI locator for the
            // adjacent table. Keep this scan to the exact 54-entry
            // SequenceManager vtable; do not walk into neighboring vtables.
            for (int slot = 0; slot < 54; slot++) {
                monitor.checkCancelled();
                Address slotAddress = sequenceManagerVftable.add((long)slot * 8L);
                if (!currentProgram.getMemory().contains(slotAddress)) break;
                long targetValue = currentProgram.getMemory().getLong(slotAddress);
                if (targetValue == 0L) {
                    out.printf("| %d | +0x%x | null | null slot |%n",
                        slot, slot * 8);
                    continue;
                }
                Address targetAddress = toAddr(Long.toHexString(targetValue));
                Function targetFunction = currentProgram.getFunctionManager()
                    .getFunctionAt(targetAddress);
                if (targetFunction == null) {
                    targetFunction = currentProgram.getFunctionManager()
                        .getFunctionContaining(targetAddress);
                }
                if (targetFunction == null) {
                    out.printf("| %d | +0x%x | `%s` | function not recovered |%n",
                        slot, slot * 8, targetAddress);
                    continue;
                }
                sequenceManagerFunctionCount++;
                out.printf("| %d | +0x%x | `%s` | `%s` |%n",
                    slot, slot * 8, targetAddress, targetFunction.getName());
                if (!selected.containsKey(targetFunction.getEntryPoint()) &&
                    selected.size() < MAX_FUNCTIONS) {
                    selected.put(targetFunction.getEntryPoint(), targetFunction);
                    queue.addLast(new Work(targetFunction, 0));
                }
                if (!sequenceManagerMethods.contains(targetFunction)) {
                    sequenceManagerMethods.addLast(targetFunction);
                }
            }
            out.println();
            out.println("### Unclassified owner-offset candidates inside SequenceManager methods");
            out.println();
            out.println("These instructions use a displacement that matches one of the 28 resolved owner slots. The base register is not proven to be the S5API owner; equal numeric offsets also occur in C++ vtables and ordinary object fields.");
            out.println();
            out.println("| Method | Entry | Site | Matching owner offset | Instruction |");
            out.println("|---|---:|---:|---:|---|");
            // Resolver order is the recovered VSM GetProcAddress order. The
            // module handle occupies +0x150; these are the 28 function pointers
            // at owner offsets +0x158 through +0x230 (one-based report slots).
                        String[] sequenceS5Offsets = new String[s5ApiOwnerSlots.length];
            for (int slotIndex = 0; slotIndex < s5ApiOwnerSlots.length; slotIndex++) {
                sequenceS5Offsets[slotIndex] = s5ApiOwnerSlots[slotIndex][2];
            }
            int sequenceManagerS5AccessCount = 0;
            for (Function method : sequenceManagerMethods) {
                InstructionIterator methodInstructions =
                    currentProgram.getListing().getInstructions(method.getBody(), true);
                while (methodInstructions.hasNext()) {
                    monitor.checkCancelled();
                    Instruction instruction = methodInstructions.next();
                    long matchedOffset = -1L;
                    boolean isCall = instruction.getFlowType().isCall();
                    for (int operand = 0; operand < instruction.getNumOperands(); operand++) {
                        boolean hasRegister = false;
                        long operandOffset = -1L;
                        for (Object operandObject : instruction.getOpObjects(operand)) {
                            if (operandObject instanceof ghidra.program.model.lang.Register) {
                                hasRegister = true;
                            } else if (operandObject instanceof ghidra.program.model.scalar.Scalar) {
                                long value = ((ghidra.program.model.scalar.Scalar)operandObject)
                                    .getUnsignedValue();
                                for (String offset : sequenceS5Offsets) {
                                    if (value == Long.parseLong(offset, 16)) {
                                        operandOffset = value;
                                        break;
                                    }
                                }
                            }
                        }
                        if (hasRegister && operandOffset >= 0) {
                            matchedOffset = operandOffset;
                            break;
                        }
                    }
                    if (matchedOffset < 0) continue;
                    if (isStackFrameDisplacement(method, instruction, matchedOffset)) continue;
                    sequenceManagerS5AccessCount++;
                    out.printf("| `%s` | `%s` | `%s` | +0x%x | `%s`%n",
                        method.getName(), method.getEntryPoint(), instruction.getAddress(),
                        matchedOffset, instruction.toString());
                }
            }
            if (sequenceManagerS5AccessCount == 0) {
                out.println("| - | - | - | - | no candidate accesses to any of the 28 S5API owner slot offsets in this vtable |");
            }
            out.println();
            out.println("- Enumerated SequenceManager methods: " + sequenceManagerFunctionCount);
            out.println("- Unclassified offset candidates in those methods: " + sequenceManagerS5AccessCount);
            out.println();

            out.println("## Indirect calls matching S5API owner-slot displacements (base unproven)");
            out.println();
            out.println("| Candidate export by displacement | Slot | Matching owner offset | Caller | Entry | Call site | Instruction |");
            out.println("|---|---:|---:|---|---:|---:|---|");
            out.println();
            out.println("A displacement match alone does not prove that the base register points to the S5API owner or its inline function table. Treat these as cross-reference candidates only; this scan intentionally does not label them confirmed S5API calls.");
            String[][] indirectExportSlots = s5ApiOwnerSlots;
            int indirectExportCallCount = 0;
            ghidra.program.model.listing.Listing exportListing = currentProgram.getListing();
            ghidra.program.model.address.AddressSetView exportMemory =
                currentProgram.getMemory().getAllInitializedAddressSet();
            InstructionIterator exportInstructions =
                exportListing.getInstructions(exportMemory, true);
            while (exportInstructions.hasNext()) {
                monitor.checkCancelled();
                Instruction instruction = exportInstructions.next();
                if (!instruction.getFlowType().isCall()) continue;
                long displacement = -1L;
                boolean hasRegisterBase = false;
                for (int operand = 0; operand < instruction.getNumOperands(); operand++) {
                    boolean operandHasRegister = false;
                    long operandDisplacement = -1L;
                    for (Object operandObject : instruction.getOpObjects(operand)) {
                        if (operandObject instanceof ghidra.program.model.lang.Register) {
                            operandHasRegister = true;
                        } else if (operandObject instanceof ghidra.program.model.scalar.Scalar) {
                            long value = ((ghidra.program.model.scalar.Scalar) operandObject).getUnsignedValue();
                            for (String[] slot : indirectExportSlots) {
                                if (value == Long.parseLong(slot[2], 16)) {
                                    operandDisplacement = value;
                                    break;
                                }
                            }
                        }
                    }
                    // The base register and the slot displacement must belong
                    // to the same memory operand; a register in CALL's separate
                    // operand or a matching immediate elsewhere is not enough.
                    if (operandHasRegister && operandDisplacement >= 0) {
                        hasRegisterBase = true;
                        displacement = operandDisplacement;
                        break;
                    }
                }
                if (!hasRegisterBase || displacement < 0) continue;
                String[] matchedSlot = null;
                for (String[] slot : indirectExportSlots) {
                    if (Long.parseLong(slot[2], 16) == displacement) {
                        matchedSlot = slot;
                        break;
                    }
                }
                if (matchedSlot == null) continue;
                Function caller = currentProgram.getFunctionManager()
                    .getFunctionContaining(instruction.getAddress());
                if (caller == null) continue;
                if (isStackFrameDisplacement(caller, instruction, displacement)) continue;
                indirectExportCallCount++;
                if (!selected.containsKey(caller.getEntryPoint()) && selected.size() < MAX_FUNCTIONS) {
                    selected.put(caller.getEntryPoint(), caller);
                    queue.addLast(new Work(caller, 0));
                }
                out.printf("| `%s` | %s | 0x%s | `%s` | `%s` | `%s` | `%s` |%n",
                    matchedSlot[0], matchedSlot[1], matchedSlot[2],
                    caller.getName(), caller.getEntryPoint(), instruction.getAddress(),
                    instruction.toString());
            }
            if (indirectExportCallCount == 0) {
                out.println("| - | - | - | no indirect calls with the recovered slot displacements | - | - | - |");
            }
            out.println();

            // Some callers load the export pointer into a register and
            // execute CALL reg later. In that case the CALL instruction no
            // longer carries the owner-relative displacement. Preserve every
            // register-relative memory access to the known export-slot offsets
            // as a candidate and decompile its containing function. The candidate set covers all 28 resolved exports, not only the previously sampled six.
            out.println("## Unclassified register-relative accesses matching S5API slot displacements");
            out.println();
            out.println("| Candidate export by displacement | Slot | Matching owner offset | Caller | Entry | Site | Base register(s) | Instruction |");
            out.println("|---|---:|---:|---|---:|---:|---|---|");
            out.println();
            out.println("These are not confirmed S5API table accesses until the base register is traced to the allocated owner or to its +0x150 table base.");
            String[][] slotAccessTargets = s5ApiOwnerSlots;
            int slotAccessCount = 0;
            InstructionIterator slotAccessInstructions =
                currentProgram.getListing().getInstructions(
                    currentProgram.getMemory().getAllInitializedAddressSet(), true);
            while (slotAccessInstructions.hasNext()) {
                monitor.checkCancelled();
                Instruction instruction = slotAccessInstructions.next();
                long matchedDisplacement = -1L;
                String matchedRegisters = "";
                for (int operand = 0; operand < instruction.getNumOperands(); operand++) {
                    boolean operandHasRegister = false;
                    StringBuilder registers = new StringBuilder();
                    long operandDisplacement = -1L;
                    for (Object operandObject : instruction.getOpObjects(operand)) {
                        if (operandObject instanceof ghidra.program.model.lang.Register) {
                            ghidra.program.model.lang.Register register =
                                (ghidra.program.model.lang.Register) operandObject;
                            operandHasRegister = true;
                            if (registers.length() > 0) registers.append(",");
                            registers.append(register.getName());
                        } else if (operandObject instanceof ghidra.program.model.scalar.Scalar) {
                            long value = ((ghidra.program.model.scalar.Scalar) operandObject).getUnsignedValue();
                            for (String[] slot : slotAccessTargets) {
                                if (value == Long.parseLong(slot[2], 16)) {
                                    operandDisplacement = value;
                                    break;
                                }
                            }
                        }
                    }
                    if (operandHasRegister && operandDisplacement >= 0) {
                        matchedDisplacement = operandDisplacement;
                        matchedRegisters = registers.toString();
                        break;
                    }
                }
                if (matchedDisplacement < 0) continue;
                String[] matchedSlot = null;
                for (String[] slot : slotAccessTargets) {
                    if (Long.parseLong(slot[2], 16) == matchedDisplacement) {
                        matchedSlot = slot;
                        break;
                    }
                }
                if (matchedSlot == null) continue;
                Function caller = currentProgram.getFunctionManager()
                    .getFunctionContaining(instruction.getAddress());
                if (caller == null) continue;
                if (isStackFrameDisplacement(caller, instruction, matchedDisplacement)) continue;
                slotAccessCount++;
                if (!selected.containsKey(caller.getEntryPoint()) && selected.size() < MAX_FUNCTIONS) {
                    selected.put(caller.getEntryPoint(), caller);
                    queue.add(new Work(caller, 0));
                }
                out.printf("| `%s` | %s | 0x%s | `%s` | `%s` | `%s` | `%s` | `%s` |%n",
                    matchedSlot[0], matchedSlot[1], matchedSlot[2],
                    caller.getName(), caller.getEntryPoint(), instruction.getAddress(),
                    matchedRegisters, instruction.toString());
            }
            if (slotAccessCount == 0) {
                out.println("| - | - | - | no register-relative accesses to the recovered slot offsets | - | - | - | - |");
            }
            out.println();

            out.println("## Known displacement-collision cases");
            out.println();
            out.println("The following functions contain offsets that numerically match S5API slots, but their base objects are independently identified and must not be treated as S5API owners:");
            out.println();
            out.println("- `FUN_18003f670`: constructs a 0x2C0-byte `Yamaha::VOCALOID::VSM::Clipboard` object (RTTI TypeDescriptor `.?AVClipboard@VSM@VOCALOID@Yamaha@@`, vftable 0x18035B728). It zero-initializes the object qwords, including +0x158..+0x230. The paired `FUN_18003b100` cleanup releases 28 repeated 0x18-byte members at +0x20, +0x38, ..., +0x2A8. These are Clipboard members, not copied S5API pointers.");
            out.println("- `FUN_18003a1b0`: after RTTI-casting a track to `MidiTrack`, reads +0x1A0 and +0x1A8 as the begin/end pointers of its 0x10-byte-stride MIDI-part vector. These fields belong to the MidiTrack object, not an S5API table.");
            out.println("- Exported `VIS_VSM_WIVSMSequence_*`, `VIS_VSM_WIVSMClipboard_*`, and `VIS_VSM_WIVSMMidiTrack_*` wrappers RTTI-check their interface object and call through its first-qword vftable at matching displacements such as +0x158, +0x160, and +0x168. Those are C++ interface virtual calls, not S5API-table calls.");
            out.println("- `FUN_1800647f0`: copies entry RSP into RAX, establishes RBP from RAX-0x3D8, and reserves 0x498 bytes. Its RBP+0x158..+0x238 operands are stack-local request/descriptor state.");
            out.println("- `FUN_180065460`: reserves 0x310 bytes with SUB RSP. Its RSP+0x158..+0x230 operands are stack workspace, not S5API owner fields.");
            out.println("- `FUN_180074d20`: establishes RBP as RSP-0x210 and reserves 0x310 bytes. Its RBP+0x158..+0x230 operands are stack-local worker state.");
            out.println();
            out.println("## Instructions containing S5API owner-offset constants");
            out.println();
            out.println("The module handle is stored at owner +0x238; the inline table begins at owner +0x150 and its 28 function pointers occupy owner +0x158 through +0x230. These scalar/operand matches are cross-reference candidates, not owner-pointer proof.");
            out.println();
            out.println("| Function | Entry | Instruction |");
            out.println("|---|---:|---|");
            int slotUseCount = 0;
            ghidra.program.model.listing.Listing listing = currentProgram.getListing();
            ghidra.program.model.address.AddressSetView memory = currentProgram.getMemory().getAllInitializedAddressSet();
            InstructionIterator allInstructions = listing.getInstructions(memory, true);
            while (allInstructions.hasNext()) {
                monitor.checkCancelled();
                Instruction instruction = allInstructions.next();
                boolean slotUse = false;
                for (int operand = 0; operand < instruction.getNumOperands(); operand++) {
                    for (Object operandObject : instruction.getOpObjects(operand)) {
                        if (operandObject instanceof ghidra.program.model.scalar.Scalar) {
                            long value = ((ghidra.program.model.scalar.Scalar) operandObject).getUnsignedValue();
                            if (value == 0x150L || value == 0x158L || value == 0x238L) slotUse = true;
                        }
                    }
                }
                if (!slotUse) continue;
                Function owner = currentProgram.getFunctionManager().getFunctionContaining(instruction.getAddress());
                if (owner == null) continue;
                slotUseCount++;
                out.printf("| %s | %s | %s |%n", owner.getName(), owner.getEntryPoint(), instruction.toString());
                if (!selected.containsKey(owner.getEntryPoint()) && selected.size() < MAX_FUNCTIONS) {
                    selected.put(owner.getEntryPoint(), owner);
                    queue.addLast(new Work(owner, 0));
                }
            }
            if (slotUseCount == 0) out.println("| - | - | no immediate slot-offset uses found |");
            out.println();
            out.println("## Region-render handle creation and callback callsite provenance");
            out.println();
            out.println("Trace both the direct callers and the target bodies for the VSM region worker, parameter builder, parent renderer and async callback. In particular, preserve the indirect provider +0xB0 invocation's register/stack inputs so the third argument passed to S5API Func_6b47c126 can be traced back to its float-array producer.");
            out.println();
            out.println("| Target | Function | Entry | Direct caller | Caller entry | Call site |");
            out.println("|---:|---|---:|---|---:|---:|");
            String[][] regionTargets = {
                {"180081310", "region render worker"},
                {"180082380", "region render coordinator"},
                {"180082b80", "S5RendererParams builder"},
                {"18009e3c0", "parent renderer / async callback capture"},
                {"18009fef0", "renderAsyncRegion callback"}
            };
            for (String[] target : regionTargets) {
                monitor.checkCancelled();
                Address targetAddress = toAddr(target[0]);
                Function targetFunction =
                    currentProgram.getFunctionManager().getFunctionAt(targetAddress);
                if (targetFunction == null) {
                    targetFunction = currentProgram.getFunctionManager()
                        .getFunctionContaining(targetAddress);
                }
                if (targetFunction != null &&
                    !selected.containsKey(targetFunction.getEntryPoint()) &&
                    selected.size() < MAX_FUNCTIONS) {
                    selected.put(targetFunction.getEntryPoint(), targetFunction);
                    queue.addLast(new Work(targetFunction, 0));
                }
                ReferenceIterator refs =
                    currentProgram.getReferenceManager().getReferencesTo(targetAddress);
                int callerCount = 0;
                while (refs.hasNext()) {
                    monitor.checkCancelled();
                    Reference ref = refs.next();
                    if (!ref.getReferenceType().isCall()) continue;
                    Function caller = currentProgram.getFunctionManager()
                        .getFunctionContaining(ref.getFromAddress());
                    if (caller == null) continue;
                    callerCount++;
                    if (!selected.containsKey(caller.getEntryPoint()) &&
                        selected.size() < MAX_FUNCTIONS) {
                        selected.put(caller.getEntryPoint(), caller);
                        queue.addLast(new Work(caller, 0));
                    }
                    out.printf("| %s at %s | %s | %s | %s | %s | %s |%n",
                        target[1], targetAddress,
                        targetFunction == null ? "not recovered" : targetFunction.getName(),
                        targetFunction == null ? "-" : targetFunction.getEntryPoint(),
                        caller.getName(), caller.getEntryPoint(), ref.getFromAddress());
                    out.println();
                    out.println("### Callsite window: " + caller.getName() + " -> " +
                        target[1] + " at " + ref.getFromAddress());
                    out.println();
                    out.println("```asm");
                    InstructionIterator callerInstructions =
                        currentProgram.getListing().getInstructions(caller.getBody(), true);
                    ArrayDeque<Instruction> preceding = new ArrayDeque<>();
                    boolean foundCallsite = false;
                    int afterCallsite = 0;
                    while (callerInstructions.hasNext()) {
                        monitor.checkCancelled();
                        Instruction ins = callerInstructions.next();
                        if (!foundCallsite) {
                            if (ins.getAddress().equals(ref.getFromAddress())) {
                                for (Instruction prior : preceding) {
                                    out.println(prior.getAddress() + "  " + prior.toString());
                                }
                                out.println(ins.getAddress() + "  " + ins.toString() + "  ; <== call");
                                foundCallsite = true;
                            } else {
                                preceding.addLast(ins);
                                while (preceding.size() > 96) preceding.removeFirst();
                            }
                        } else {
                            out.println(ins.getAddress() + "  " + ins.toString());
                            afterCallsite++;
                            if (afterCallsite >= 20) break;
                        }
                    }
                    out.println("```");
                    out.println();
                }
                if (callerCount == 0) {
                    out.printf("| %s at %s | %s | %s | no direct callsite recovered | - | - |%n",
                        target[1], targetAddress,
                        targetFunction == null ? "not recovered" : targetFunction.getName(),
                        targetFunction == null ? "-" : targetFunction.getEntryPoint());
                }
            }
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

            out.println("## Call-closure decompilation");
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
                    DecompileResults result = decompiler.decompileFunction(f, 25, monitor);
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
        println("VSM report written: " + outFile.getAbsolutePath());
    }

    /**
     * Returns true when the function prologue establishes RBP as a stack
     * frame pointer. This lets the slot-displacement scans discard local stack
     * fields such as [RBP+0x1a0], which are not object-relative S5API slots.
     */
    private boolean usesStackFrameRbp(Function function) {
        Address entry = function.getEntryPoint();
        Boolean cached = stackFrameRbpCache.get(entry);
        if (cached != null) return cached.booleanValue();

        boolean found = false;
        boolean raxWasCopiedFromRsp = false;
        InstructionIterator instructions =
            currentProgram.getListing().getInstructions(function.getBody(), true);
        int inspected = 0;
        while (instructions.hasNext() && inspected < 32) {
            Instruction instruction = instructions.next();
            inspected++;
            String compact = instruction.toString().toUpperCase().replaceAll("\\s+", "");
            if (compact.startsWith("MOVRAX,RSP")) {
                raxWasCopiedFromRsp = true;
            }
            if (compact.startsWith("LEARBP,[RSP") ||
                compact.startsWith("MOVRBP,RSP") ||
                (raxWasCopiedFromRsp && compact.startsWith("LEARBP,[RAX"))) {
                found = true;
                break;
            }
        }
        stackFrameRbpCache.put(entry, Boolean.valueOf(found));
        return found;
    }

    /**
     * Returns the fixed stack allocation introduced by the function prologue.
     * We conservatively recognize only SUB RSP, immediate in the first 32
     * instructions. Other stack-pointer transformations remain unclassified.
     */
    private long stackFrameRspAllocation(Function function) {
        Address entry = function.getEntryPoint();
        Long cached = stackFrameRspAllocationCache.get(entry);
        if (cached != null) return cached.longValue();

        long allocation = 0L;
        InstructionIterator instructions =
            currentProgram.getListing().getInstructions(function.getBody(), true);
        int inspected = 0;
        while (instructions.hasNext() && inspected < 32) {
            Instruction instruction = instructions.next();
            inspected++;
            if (!"SUB".equalsIgnoreCase(instruction.getMnemonicString()) ||
                instruction.getNumOperands() < 2) continue;

            boolean destinationIsRsp = false;
            long immediate = -1L;
            for (Object object : instruction.getOpObjects(0)) {
                if (object instanceof ghidra.program.model.lang.Register &&
                    "RSP".equalsIgnoreCase(
                        ((ghidra.program.model.lang.Register)object).getName())) {
                    destinationIsRsp = true;
                }
            }
            for (Object object : instruction.getOpObjects(1)) {
                if (object instanceof ghidra.program.model.scalar.Scalar) {
                    immediate = ((ghidra.program.model.scalar.Scalar)object).getUnsignedValue();
                }
            }
            if (destinationIsRsp && immediate >= 0L) {
                allocation = Math.max(allocation, immediate);
            }
        }

        stackFrameRspAllocationCache.put(entry, Long.valueOf(allocation));
        return allocation;
    }

    /**
     * Tests whether a matching displacement belongs to a proven local stack
     * operand. RBP is filtered only if the prologue explicitly establishes
     * RBP from RSP. RSP is filtered only for displacements within a fixed SUB
     * RSP allocation observed near the function entry. Unknown bases remain
     * candidates for manual review.
     */
    private boolean isStackFrameDisplacement(
            Function function, Instruction instruction, long displacement) {
        boolean hasRbpFrame = usesStackFrameRbp(function);
        long rspAllocation = stackFrameRspAllocation(function);
        for (int operand = 0; operand < instruction.getNumOperands(); operand++) {
            boolean usesRbp = false;
            boolean usesRsp = false;
            boolean usesDisplacement = false;
            for (Object operandObject : instruction.getOpObjects(operand)) {
                if (operandObject instanceof ghidra.program.model.lang.Register) {
                    ghidra.program.model.lang.Register register =
                        (ghidra.program.model.lang.Register) operandObject;
                    if ("RBP".equalsIgnoreCase(register.getName())) usesRbp = true;
                    if ("RSP".equalsIgnoreCase(register.getName())) usesRsp = true;
                } else if (operandObject instanceof ghidra.program.model.scalar.Scalar) {
                    long value = ((ghidra.program.model.scalar.Scalar)operandObject)
                        .getUnsignedValue();
                    if (value == displacement) usesDisplacement = true;
                }
            }
            if (usesDisplacement && usesRbp && hasRbpFrame) return true;
            if (usesDisplacement && usesRsp && rspAllocation > 0L &&
                displacement <= rspAllocation) return true;
        }
        return false;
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
