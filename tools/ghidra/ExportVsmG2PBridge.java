// Static Ghidra trace of VSM's public G2P/phoneme-service and Note ABI.
// This identifies the VSM-side bridge to language-specific G2PA managers.
// It does not execute G2PA code or claim that native structures are portable.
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
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;

public class ExportVsmG2PBridge extends GhidraScript {
    private static final int MAX_DIRECT_CALLERS = 100;
    private static final int MAX_CALLEES_PER_TARGET = 24;
    private static final int WINDOW_BEFORE = 18;

    private static final String[] TARGETS = {
        "VIS_VSM_WIVSMSequenceManager_phonemeService",
        "VIS_VSM_PhonemeService_candidatePhonemes",
        "VIS_VSM_PhonemeService_defaultLyricsSegment",
        "VIS_VSM_PhonemeService_deleteNoteByLangID",
        "VIS_VSM_PhonemeService_langPriority",
        "VIS_VSM_PhonemeService_normalizeAllLyrics",
        "VIS_VSM_PhonemeService_normalizeAllPhonemes",
        "VIS_VSM_PhonemeService_normalizeRangedPhonemes",
        "VIS_VSM_PhonemeService_presetDefaultLyrics",
        "VIS_VSM_PhonemeService_presetDefaultLyricsPhonemesCount",
        "VIS_VSM_PhonemeService_presetDefaultPhonemes",
        "VIS_VSM_PhonemeService_setG2PAManager",
        "VIS_VSM_PhonemeService_setG2PAManagerIF",
        "VIS_VSM_PhonemeService_setLangPriority",
        "VIS_VSM_PhonemeService_setLyricsAndPhonemesByAutoPriority",
        "VIS_VSM_PhonemeService_setLyricsAndPhonemesByLangID",
        "VIS_VSM_PhonemeService_setPhonemesByLangID",
        "VIS_VSM_PhonemeService_setSyllableSegArrayByLangID",
        "VIS_VSM_PhonemeService_setUserDefaultLyrics",
        "VIS_VSM_PhonemeService_setUserDefaultPhonemes",
        "VIS_VSM_PhonemeService_setUserDefaultVoiceBankNativeLangID",
        "VIS_VSM_PhonemeService_userDefaultLyrics",
        "VIS_VSM_PhonemeService_userDefaultPhonemes",
        "VIS_VSM_PhonemeService_userDefaultVoiceBankNativeLangID",
        "VIS_VSM_CandidateSyllableArray_destroy",
        "VIS_VSM_CandidateSyllableArray_langID",
        "VIS_VSM_CandidateSyllableArray_size",
        "VIS_VSM_CandidateSyllableArray_syllableSegArray",
        "VIS_VSM_LyricsSegment_destroy",
        "VIS_VSM_LyricsSegment_langID",
        "VIS_VSM_LyricsSegment_lyrics",
        "VIS_VSM_LyricsSegment_phonemes",
        "VIS_VSM_WIVSMMidiPart_g2paManagerTargetNote",
        "VIS_VSM_WIVSMMidiPart_getG2PAMidiPart",
        "VIS_VSM_WIVSMMidiTrack_name",
        "VIS_VSM_WIVSMMidiTrack_voiceName",
        "VIS_VSM_WIVSMMidiTrack_secondaryVoiceName",
        "VIS_VSM_WIVSMMidiTrack_voiceBankID",
        "VIS_VSM_WIVSMMidiTrack_secondaryVoiceBankID",
        "VIS_VSM_WIVSMMidiTrack_voiceTypeID",
        "VIS_VSM_WIVSMMidiTrack_setVoiceBank",
        "VIS_VSM_WIVSMMidiTrack_setVoiceBankID",
        "VIS_VSM_WIVSMMidiTrack_setSecondaryVoiceBankID",
        "VIS_VSM_WIVSMMidiTrack_setVoiceTypeID",
        "VIS_VSM_WIVSMMidiTrack_normalizeAllPhonemes",
        "VIS_VSM_WIVSMNote_acceptablePhonemePositionRange",
        "VIS_VSM_WIVSMNote_beginPhonemePosition",
        "VIS_VSM_WIVSMNote_consonantOffset",
        "VIS_VSM_WIVSMNote_endPhonemePosition",
        "VIS_VSM_WIVSMNote_getG2PANote",
        "VIS_VSM_WIVSMNote_isValidPhonemes",
        "VIS_VSM_WIVSMNote_langID",
        "VIS_VSM_WIVSMNote_lyric",
        "VIS_VSM_WIVSMNote_numOriginalPhonemePosition",
        "VIS_VSM_WIVSMNote_numPhonemePosition",
        "VIS_VSM_WIVSMNote_originalPhonemePosition",
        "VIS_VSM_WIVSMNote_phonemePosition",
        "VIS_VSM_WIVSMNote_phonemes",
        "VIS_VSM_WIVSMNote_resetAllEditedPhonemePosition",
        "VIS_VSM_WIVSMNote_resetEditedPhonemePosition",
        "VIS_VSM_WIVSMNote_setEditedPhonemePosition",
        "VIS_VSM_WIVSMNote_setLangID",
        "VIS_VSM_WIVSMNote_setLyric",
        "VIS_VSM_WIVSMNote_setPhonemes"
    };

    @Override
    public void run() throws Exception {
        String[] args = getScriptArgs();
        if (args.length < 1) {
            throw new IllegalArgumentException("Usage: ExportVsmG2PBridge.java <output.md>");
        }
        File output = new File(args[0]);
        if (output.getParentFile() != null) output.getParentFile().mkdirs();

        Map<String, Function> targets = new LinkedHashMap<>();
        Map<String, Symbol> symbols = new LinkedHashMap<>();
        LinkedHashMap<Address, Function> callerFunctions = new LinkedHashMap<>();
        LinkedHashMap<Address, Function> directCallees = new LinkedHashMap<>();

        for (String targetName : TARGETS) {
            monitor.checkCancelled();
            Symbol symbol = findPrimarySymbol(targetName);
            if (symbol == null) continue;
            Function function = currentProgram.getFunctionManager().getFunctionAt(symbol.getAddress());
            if (function == null) {
                function = currentProgram.getFunctionManager().getFunctionContaining(symbol.getAddress());
            }
            if (function == null) continue;
            targets.put(targetName, function);
            symbols.put(targetName, symbol);

            ReferenceIterator references =
                currentProgram.getReferenceManager().getReferencesTo(function.getEntryPoint());
            int callerCount = 0;
            while (references.hasNext() && callerCount < MAX_DIRECT_CALLERS) {
                monitor.checkCancelled();
                Reference reference = references.next();
                if (!reference.getReferenceType().isCall()) continue;
                Function caller = currentProgram.getFunctionManager()
                    .getFunctionContaining(reference.getFromAddress());
                if (caller != null) {
                    callerFunctions.put(caller.getEntryPoint(), caller);
                    callerCount++;
                }
            }

            InstructionIterator instructions =
                currentProgram.getListing().getInstructions(function.getBody(), true);
            int calleeCount = 0;
            while (instructions.hasNext() && calleeCount < MAX_CALLEES_PER_TARGET) {
                Instruction instruction = instructions.next();
                for (Reference reference : instruction.getReferencesFrom()) {
                    if (!reference.getReferenceType().isCall()) continue;
                    Function callee = currentProgram.getFunctionManager()
                        .getFunctionAt(reference.getToAddress());
                    if (callee == null) callee = currentProgram.getFunctionManager()
                        .getFunctionContaining(reference.getToAddress());
                    if (callee != null && !callee.getEntryPoint().equals(function.getEntryPoint())) {
                        directCallees.put(callee.getEntryPoint(), callee);
                        calleeCount++;
                    }
                    if (calleeCount >= MAX_CALLEES_PER_TARGET) break;
                }
            }
        }

        // Resolve all exported SequenceManager wrappers so virtual setter/getter
        // dispatches can be compared with the concrete SequenceManager vtable.
        SymbolIterator sequenceManagerSymbols = currentProgram.getSymbolTable().getAllSymbols(true);
        while (sequenceManagerSymbols.hasNext()) {
            monitor.checkCancelled();
            Symbol symbol = sequenceManagerSymbols.next();
            String symbolName = symbol.getName();
            if (!symbolName.startsWith("VIS_VSM_WIVSMSequenceManager_")) continue;
            Function function = currentProgram.getFunctionManager().getFunctionAt(symbol.getAddress());
            if (function == null) function = currentProgram.getFunctionManager().getFunctionContaining(symbol.getAddress());
            if (function == null) continue;
            targets.put(symbolName, function);
            symbols.put(symbolName, symbol);
        }

        try (PrintWriter out = new PrintWriter(Files.newBufferedWriter(
                output.toPath(), StandardCharsets.UTF_8))) {
            out.println("# VSM G2P and phone-editing ABI trace");
            out.println();
            out.println("> Static Ghidra analysis only. VSM.dll and G2P language modules are not executed.");
            out.println();
            out.println("- Program: `" + currentProgram.getName() + "`");
            out.println("- Architecture: `" +
                currentProgram.getLanguage().getLanguageID().getIdAsString() + "`");
            out.println("- Requested symbols: " + TARGETS.length);
            out.println("- Resolved functions: " + targets.size());
            out.println("- Distinct direct callers: " + callerFunctions.size());
            out.println("- Distinct direct callees: " + directCallees.size());
            out.println();

            out.println("## Resolved VSM entry points");
            out.println();
            out.println("| Export | Address | Prototype | Body bytes |");
            out.println("|---|---:|---|---:|");
            for (Map.Entry<String, Function> entry : targets.entrySet()) {
                Function function = entry.getValue();
                out.printf("| `%s` | `%s` | `%s` | %d |%n",
                    entry.getKey(), function.getEntryPoint(), prototype(function),
                    function.getBody().getNumAddresses());
            }
            out.println();

            out.println("## Target decompilation and callsite windows");
            out.println();
            DecompInterface decompiler = new DecompInterface();
            decompiler.setOptions(new DecompileOptions());
            decompiler.openProgram(currentProgram);
            try {
                for (Map.Entry<String, Function> entry : targets.entrySet()) {
                    monitor.checkCancelled();
                    Function function = entry.getValue();
                    Symbol symbol = symbols.get(entry.getKey());
                    out.println("### " + entry.getKey());
                    out.println();
                    out.println("- Address: `" + function.getEntryPoint() + "`");
                    out.println("- Symbol type: " + symbol.getSymbolType());
                    out.println("- Prototype: `" + prototype(function) + "`");
                    out.println("- Body bytes: " + function.getBody().getNumAddresses());
                    out.println();
                    out.println("**Direct callers**");
                    out.println();
                    ReferenceIterator references =
                        currentProgram.getReferenceManager().getReferencesTo(function.getEntryPoint());
                    int count = 0;
                    while (references.hasNext() && count < MAX_DIRECT_CALLERS) {
                        Reference reference = references.next();
                        if (!reference.getReferenceType().isCall()) continue;
                        Function caller = currentProgram.getFunctionManager()
                            .getFunctionContaining(reference.getFromAddress());
                        out.println("- " +
                            (caller == null ? "<unknown>" : caller.getName() + " at " + caller.getEntryPoint()) +
                            " / " + reference.getFromAddress() + " [" + reference.getReferenceType() + "]");
                        if (caller != null) {
                            out.println("~~~asm");
                            printWindow(out, caller, reference.getFromAddress());
                            out.println("~~~");
                        }
                        count++;
                    }
                    if (count == 0) out.println("- No direct call xrefs recovered; may be externally invoked.");
                    DecompileResults result = decompiler.decompileFunction(function, 30, monitor);
                    if (result != null && result.decompileCompleted() &&
                        result.getDecompiledFunction() != null) {
                        out.println();
                        out.println("~~~c");
                        out.println(result.getDecompiledFunction().getC());
                        out.println("~~~");
                    } else {
                        out.println("- Decompilation unavailable: " +
                            (result == null ? "no result" : result.getErrorMessage()));
                    }
                    out.println();
                }
            } finally {
                decompiler.dispose();
            }

            out.println("## Direct caller function inventory");
            out.println();
            out.println("| Function | Entry | Body bytes | Prototype |");
            out.println("|---|---:|---:|---|");
            for (Function function : callerFunctions.values()) {
                out.printf("| `%s` | `%s` | %d | `%s` |%n",
                    function.getName(), function.getEntryPoint(),
                    function.getBody().getNumAddresses(), prototype(function));
            }
            out.println();

            out.println("## Direct callees referenced by target wrappers");
            out.println();
            out.println("| Function | Entry | Body bytes | Prototype |");
            out.println("|---|---:|---:|---|");
            for (Function function : directCallees.values()) {
                out.printf("| `%s` | `%s` | %d | `%s` |%n",
                    function.getName(), function.getEntryPoint(),
                    function.getBody().getNumAddresses(), prototype(function));
            }
            out.println();

            out.println("## Export-name reference inventory");
            out.println();
            out.println("This is an export-symbol and string-reference inventory only. It is not a concrete RTTI or vtable recovery; the separately recovered vtable table below is the authoritative class dispatch map.");
            out.println();
            out.println("| Symbol | Address | Type | Reference source | Source function | Source instruction |");
            out.println("|---|---:|---|---:|---|---|");
            SymbolIterator allSymbols = currentProgram.getSymbolTable().getAllSymbols(true);
            int metadataSymbolCount = 0;
            int metadataReferenceCount = 0;
            while (allSymbols.hasNext()) {
                monitor.checkCancelled();
                Symbol candidate = allSymbols.next();
                String symbolName = candidate.getName();
                if (!(symbolName.contains("PhonemeService") ||
                      symbolName.contains("IG2PANote") ||
                      symbolName.contains("G2PANote") ||
                      symbolName.contains("IG2PAMidiPart") ||
                      symbolName.contains("G2PAMidiPart") ||
                      symbolName.contains("SyllableSegArray") ||
                      symbolName.contains("MidiTrack") ||
                      symbolName.contains("SequenceManager"))) {
                    continue;
                }
                metadataSymbolCount++;
                ReferenceIterator metadataReferences =
                    currentProgram.getReferenceManager().getReferencesTo(candidate.getAddress());
                int perSymbolReferences = 0;
                while (metadataReferences.hasNext() && perSymbolReferences < 120) {
                    monitor.checkCancelled();
                    Reference reference = metadataReferences.next();
                    Address sourceAddress = reference.getFromAddress();
                    Function sourceFunction = currentProgram.getFunctionManager()
                        .getFunctionContaining(sourceAddress);
                    Instruction sourceInstruction =
                        currentProgram.getListing().getInstructionAt(sourceAddress);
                    out.printf("| `%s` | `%s` | %s | `%s` | %s | `%s` |%n",
                        escape(symbolName), candidate.getAddress(), candidate.getSymbolType(),
                        sourceAddress,
                        sourceFunction == null ? "<data or unknown>" : escape(sourceFunction.getName()),
                        sourceInstruction == null ? "<not an instruction>" :
                            escape(sourceInstruction.toString()));
                    perSymbolReferences++;
                    metadataReferenceCount++;
                }
                if (perSymbolReferences == 0) {
                    out.printf("| `%s` | `%s` | %s | - | - | - |%n",
                        escape(symbolName), candidate.getAddress(), candidate.getSymbolType());
                }
            }
            out.println();
            out.println("- Matching exported/interface symbols: " + metadataSymbolCount);
            out.println("- References to matching symbols: " + metadataReferenceCount);
            out.println();

            out.println("## RTTI-resolved VSM service vtables");
            out.println();
            out.println("The class/type-descriptor scan of the supplied VSM.dll resolves the concrete Yamaha::VOCALOID::VSM::PhonemeService vftable at 0x18035a6c0. The VSM CandidateSyllableArray class vftable is at 0x18035a620. These tables are distinct from the exported wrapper entry points.");
            out.println();
            dumpVtable(out, "Yamaha::VOCALOID::VSM::PhonemeService", 0x18035a6c0L, 34);
            dumpVtableConstructionReferences(out,
                "Yamaha::VOCALOID::VSM::PhonemeService", 0x18035a6c0L);
            dumpVtable(out, "Yamaha::VOCALOID::VSM::CandidateSyllableArray", 0x18035a620L, 5);
            dumpVtable(out, "Yamaha::VOCALOID::VSM::G2PANote adapter", 0x180363b68L, 13);
            dumpVtable(out, "Yamaha::VOCALOID::VSM::G2PAMidiPart adapter", 0x180363378L, 9);
            dumpVtable(out, "Yamaha::VOCALOID::VSM::IMidiTrack interface", 0x18035a280L, 26);
            dumpVtable(out, "Yamaha::VOCALOID::VSM::SequenceManager", 0x18035b358L, 54);
            dumpVtableFunctionBodies(out, "Yamaha::VOCALOID::VSM::SequenceManager", 0x18035b358L, 54);
            List<Address> concreteMidiTrackSlotC0Targets =
                dumpConcreteMidiTrackVtables(out);
            List<Address> sequenceManagerSlotA0Targets =
                dumpConcreteSequenceManagerVtables(out);
            dumpRttiTypeVtables(out, 0x1803f93d0L, "SequenceManager RTTI comparison target", 0xb0L);
            dumpRttiTypeVtables(out, 0x1803f90c8L, "VSM Note setter RTTI comparison target", 0x1f0L);
            int[] notePhonemeSlots = { 20, 21, 62 }; // +0xA0 getter, +0xA8 validity, +0x1F0 setter.
            dumpSelectedVtableMethods(out, "VSM Note RTTI candidate object offset +0x8",
                0x180363ea8L, notePhonemeSlots);
            dumpSelectedVtableMethods(out, "VSM Note RTTI candidate object offset +0x0",
                0x180363f38L, notePhonemeSlots);
            out.println();

            out.println("## Note phoneme-position helper decompilation");
            out.println();
            Address midiTrackInterfaceVtable = toAddr("18035a280");
            long midiTrackSlotC0Target = currentProgram.getMemory().getLong(
                midiTrackInterfaceVtable.add(0xc0L));
            out.println("### IMidiTrack vtable +0xC0 target");
            out.println();
            out.println("- Vtable: `0x18035a280`");
            out.println("- Slot byte offset: `+0xC0` (slot 24)");
            out.println("- Target: `0x" + Long.toHexString(midiTrackSlotC0Target) + "`");
            out.println();
            long[] helperAddresses = {
                // PhonemeService constructor, context provider and vtable targets:
                0x180032600L, 0x180034910L, 0x18003b350L,
                // +0x08 setG2PAManager, +0x18 setLangPriority,
                // +0x40 auto-priority G2P, +0x50 language G2P,
                // +0x60 set phonemes, +0x70 set syllable segments.
                0x180032980L, 0x180032a90L, 0x180032ab0L,
                0x180032b50L, 0x180032cb0L, 0x180032c00L,
                0x1800335e0L, 0x180033580L,
                0x1800340e0L, 0x1800341a0L, 0x1800342d0L,
                0x1800343f0L, 0x1800344b0L,
                // Candidate enumeration, per-language candidate generation, and record deduplication.
                0x180034f10L, 0x180035370L, 0x180031c90L, 0x180036930L,
                // CandidateSyllableArray vtable and indexed inner-array projection.
                0x180032150L, 0x180032170L, 0x180032180L, 0x1800321a0L,
                // G2PANote cursor next / alternate traversal helpers.
                0x180134ff0L, 0x1801350b0L,
                // G2PANote adapter vtable: getters/setters consumed by G2PA.
                0x1801333c0L, 0x180133420L, 0x180133430L, 0x180133480L,
                0x1801334d0L, 0x1801334f0L, 0x180133510L, 0x180133520L,
                0x180133550L, 0x1801335b0L, 0x1801335c0L, 0x1801335f0L,
                // Shared G2PA adapter terminal / scalar-deleting slot.
                0x1800161b0L,
                // G2PAMidiPart adapter methods and its note-resolution helper.
                0x180120690L, 0x180120700L, 0x180120720L, 0x180120770L,
                0x180120800L, 0x1801208b0L, 0x180120960L, 0x180120a20L,
                0x180120ad0L,
                midiTrackSlotC0Target,
                                // MidiTrack primary-vtable string/property methods near the +0xC0 accessor.
                                0x18011a1d0L, 0x18011a1f0L, 0x18011a200L, 0x18011d530L,
                                0x18011a230L, 0x18011a450L, 0x18011d320L,
                                0x18011d610L, 0x18011d630L, 0x18011d650L, 0x18011d680L,
                                0x18011d930L, 0x18011d960L, 0x18011d990L,
                                0x18011dba0L, 0x18011dbc0L,
                                0x18011d260L, 0x18011dbe0L, 0x18011de10L,
                                0x18011df90L,
                // Trace the slot-21 receiver's out-parameter construction and caller chain.
                0x18007a210L, 0x180081310L, 0x180082b80L,
                0x180085d70L, 0x180088f60L, 0x18009ae70L,
                0x1801294d0L, 0x180143960L,
                // Note phoneme setter, mode handler, position mutation and refresh helpers.
                0x1801393c0L, 0x180139420L, 0x18013c0f0L,
                0x180135e60L, 0x180136490L, 0x180136620L,
                0x180135920L, 0x180129090L,
                // Existing Note position and conversion helpers.
                0x180135590L, 0x1801356b0L, 0x1801357c0L,
                0x180135b60L, 0x1801361f0L, 0x18013c350L, 0x18013c530L,
                0x180022180L
            };
            DecompileOptions helperOptions = new DecompileOptions();
            DecompInterface helperDecompiler = new DecompInterface();
            helperDecompiler.setOptions(helperOptions);
            helperDecompiler.openProgram(currentProgram);
            try {
                for (long rawAddress : helperAddresses) {
                    monitor.checkCancelled();
                    Address address = toAddr(Long.toHexString(rawAddress));
                    Function helper = currentProgram.getFunctionManager().getFunctionAt(address);
                    if (helper == null) {
                        helper = currentProgram.getFunctionManager().getFunctionContaining(address);
                    }
                    if (helper == null) continue;
                    out.println("### " + helper.getName() + " at " + helper.getEntryPoint());
                    out.println();
                    out.println("- Prototype: `" + prototype(helper) + "`");
                    out.println("- Body bytes: " + helper.getBody().getNumAddresses());
                    ReferenceIterator references =
                        currentProgram.getReferenceManager().getReferencesTo(helper.getEntryPoint());
                    int referenceCount = 0;
                    while (references.hasNext() && referenceCount < 80) {
                        Reference reference = references.next();
                        if (!reference.getReferenceType().isCall()) continue;
                        Function caller = currentProgram.getFunctionManager()
                            .getFunctionContaining(reference.getFromAddress());
                        out.println("- Call site: " + reference.getFromAddress() +
                            " in " + (caller == null ? "<unknown>" :
                                caller.getName() + " at " + caller.getEntryPoint()));
                        referenceCount++;
                    }
                    DecompileResults result =
                        helperDecompiler.decompileFunction(helper, 45, monitor);
                    if (result != null && result.decompileCompleted() &&
                        result.getDecompiledFunction() != null) {
                        out.println();
                        out.println("~~~c");
                        out.println(result.getDecompiledFunction().getC());
                        out.println("~~~");
                    } else {
                        out.println("- Decompilation unavailable: " +
                            (result == null ? "no result" : result.getErrorMessage()));
                    }
                    out.println();
                }
                for (Address target : sequenceManagerSlotA0Targets) {
                    monitor.checkCancelled();
                    Function helper = currentProgram.getFunctionManager().getFunctionAt(target);
                    if (helper == null) helper = currentProgram.getFunctionManager().getFunctionContaining(target);
                    if (helper == null) continue;
                    out.println("### SequenceManager context-provider slot +0xA0 target " + target);
                    out.println();
                    out.println("- Function: `" + helper.getName() + "`");
                    out.println("- Prototype: `" + prototype(helper) + "`");
                    DecompileResults result = helperDecompiler.decompileFunction(helper, 45, monitor);
                    if (result != null && result.decompileCompleted() && result.getDecompiledFunction() != null) {
                        out.println();
                        out.println("~~~c");
                        out.println(result.getDecompiledFunction().getC());
                        out.println("~~~");
                    } else {
                        out.println("- Decompilation unavailable: " +
                            (result == null ? "no result" : result.getErrorMessage()));
                    }
                    out.println();
                }
            } finally {
                helperDecompiler.dispose();
            }

            dumpFunctionInstructionListing(out, 0x180133550L, "G2PANote adapter phoneme setter", 100);
            dumpFunctionInstructionListing(out, 0x180133bd0L, "G2PANote alternate phoneme update method", 100);
            dumpFunctionInstructionListing(out, 0x1801393c0L, "WIVSMNote setPhonemes vtable target", 80);
            dumpFunctionInstructionListing(out, 0x180139420L, "Note phoneme write implementation", 260);
            dumpFunctionInstructionListing(out, 0x18013c0f0L, "Note phoneme-position mode handler", 180);
            dumpFunctionInstructionListing(out, 0x180135e60L, "Note phoneme-position mutation", 220);
            dumpFunctionInstructionListing(out, 0x180135920L, "Note phoneme-position refresh", 160);
            dumpFunctionInstructionListing(out, 0x180129090L, "MidiPart edited-position range refresh", 160);
            dumpFunctionInstructionListing(out, 0x18007a210L, "Caller of FUN_180081310", 180);
            dumpFunctionInstructionListing(out, 0x180081310L, "Caller passing param_4 into FUN_180082B80", 240);
            dumpFunctionInstructionListing(out, 0x180082b80L, "FUN_180082B80 receiver setup and slot-21 calls", 360);
            dumpFunctionInstructionListing(out, 0x180085d70L, "FUN_180085D70 indirect slot-21 call", 100);
            dumpFunctionInstructionListing(out, 0x18009ae70L, "FUN_18009AE70 param_2[4] virtual calls", 360);
            dumpFunctionInstructionListing(out, 0x1801294d0L, "FUN_1801294D0 context out-parameter initializer", 260);
            dumpFunctionInstructionListing(out, 0x180143960L, "FUN_180143960 helper used by render worker", 120);

            dumpDirectCallers(out, 0x180032600L, "PhonemeService constructor", 48);
            dumpDirectCallers(out, 0x180082b80L, "FUN_180082B80 callers", 80);
            dumpDirectCallers(out, 0x18009ae70L, "FUN_18009AE70 callers", 80);
            dumpDirectCallers(out, 0x1801294d0L, "FUN_1801294D0 callers", 80);
            dumpDirectCallers(out, 0x18003b360L, "SequenceManager context-provider setter", 48);
            dumpIndirectCallsForVtableSlot(out, 0xb0L, "SequenceManager provider setter +0xB0", 160, 80);

            out.println("## Concrete MidiTrack +0xC0 implementation decompilation");
            out.println();
            DecompInterface midiTrackDecompiler = new DecompInterface();
            midiTrackDecompiler.setOptions(new DecompileOptions());
            midiTrackDecompiler.openProgram(currentProgram);
            try {
                for (Address target : concreteMidiTrackSlotC0Targets) {
                    monitor.checkCancelled();
                    Function function = currentProgram.getFunctionManager().getFunctionAt(target);
                    if (function == null) {
                        function = currentProgram.getFunctionManager().getFunctionContaining(target);
                    }
                    out.println("### Target " + target);
                    if (function == null) {
                        out.println("- No function body is defined at this target.");
                        out.println();
                        continue;
                    }
                    out.println("- Function: `" + function.getName() + "`");
                    out.println("- Prototype: `" + prototype(function) + "`");
                    DecompileResults result = midiTrackDecompiler.decompileFunction(function, 45, monitor);
                    if (result != null && result.decompileCompleted() &&
                        result.getDecompiledFunction() != null) {
                        out.println();
                        out.println("~~~c");
                        out.println(result.getDecompiledFunction().getC());
                        out.println("~~~");
                    } else {
                        out.println("- Decompilation unavailable: " +
                            (result == null ? "no result" : result.getErrorMessage()));
                    }
                    out.println();
                }
            } finally {
                midiTrackDecompiler.dispose();
            }

            out.println("## Interpretation boundary");
            out.println();
            out.println("- The exported VSM wrappers expose C++ interface dispatch and may not contain the implementation themselves.");
            out.println("- A getter named getG2PANote or getG2PAMidiPart is not automatically a portable record serializer.");
            out.println("- A phoneme-position getter/setter establishes a VSM edit position API, not automatically the time units or source-record field units.");
            out.println("- The VSM-to-S5API phone-event record producer remains a separate question; this report must not be used to invent the 0x28-byte S5API record.");
        }
        println("VSM G2P bridge report written: " + output.getAbsolutePath());
    }

    private void dumpRttiTypeVtables(PrintWriter out, long rawTypeIdentityAddress, String label,
            long interestingSlotOffset) throws Exception {
        // __std_type_info_compare receives the RTTI identity address at
        // TypeDescriptor + 0x8, not the decorated-name pointer. MSVC x64
        // TypeDescriptor stores its decorated name at TypeDescriptor + 0x10.
        Address typeIdentityAddress = toAddr(Long.toHexString(rawTypeIdentityAddress));
        if (typeIdentityAddress.getOffset() < 0x8L) {
            throw new IllegalArgumentException("RTTI comparison address is below the image base");
        }
        Address typeDescriptor = typeIdentityAddress.subtract(0x8L);
        Address decoratedNameAddress = typeDescriptor.add(0x10L);
        String decoratedName = readCString(decoratedNameAddress, 512);
        out.println("## RTTI-derived vtables for " + label);
        out.println();
        out.println("- RTTI comparison target: `" + typeIdentityAddress + "`");
        out.println("- Candidate x64 TypeDescriptor: `" + typeDescriptor + "`");
        out.println("- Decorated name address: `" + decoratedNameAddress + "`");
        out.println("- Decorated type name: `" + escape(decoratedName) + "`");
        if (decoratedName.isEmpty()) {
            out.println("- Unable to read the decorated type name.");
            out.println();
            return;
        }

        long imageBase = currentProgram.getImageBase().getOffset();
        long typeDescriptorRva = typeDescriptor.getOffset() - imageBase;
        out.println("- TypeDescriptor RVA: `0x" + Long.toHexString(typeDescriptorRva) + "`");
        out.println();

        LinkedHashSet<Address> locators = new LinkedHashSet<>();
        for (ghidra.program.model.mem.MemoryBlock block : currentProgram.getMemory().getBlocks()) {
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
        out.println("- Matching Complete Object Locators: " + locators.size());

        LinkedHashMap<Address, Address> vftableLocators = new LinkedHashMap<>();
        for (Address locator : locators) {
            int objectOffset = currentProgram.getMemory().getInt(locator.add(4L));
            out.println("- COL: `" + locator + "` / object offset=0x" + Integer.toHexString(objectOffset));
            for (ghidra.program.model.mem.MemoryBlock block : currentProgram.getMemory().getBlocks()) {
                if (!block.isInitialized() || block.isExecute()) continue;
                Address cursor = block.getStart();
                while (cursor.add(8L).compareTo(block.getEnd()) <= 0) {
                    monitor.checkCancelled();
                    if (currentProgram.getMemory().getLong(cursor) == locator.getOffset()) {
                        vftableLocators.put(cursor.add(8L), locator);
                    }
                    cursor = cursor.add(8L);
                }
            }
        }
        out.println("- Vftables found: " + vftableLocators.size());
        out.println();

        DecompInterface decompiler = new DecompInterface();
        decompiler.setOptions(new DecompileOptions());
        decompiler.openProgram(currentProgram);
        try {
            int index = 0;
            for (Map.Entry<Address, Address> entry : vftableLocators.entrySet()) {
                monitor.checkCancelled();
                Address vftable = entry.getKey();
                Address locator = entry.getValue();
                int objectOffset = currentProgram.getMemory().getInt(locator.add(4L));
                Address slotAddress = vftable.add(interestingSlotOffset);
                if (!currentProgram.getMemory().contains(slotAddress) ||
                    !currentProgram.getMemory().contains(slotAddress.add(7L))) continue;
                Address target = toAddr(Long.toHexString(currentProgram.getMemory().getLong(slotAddress)));
                out.println("### " + label + " vtable candidate " + index);
                out.println("- COL object offset: `0x" + Integer.toHexString(objectOffset) + "`");
                out.println("- Vftable: `" + vftable + "`");
                out.println("- Slot `+0x" + Long.toHexString(interestingSlotOffset) + "` target: `" + target + "`");
                dumpVtable(out, label + " candidate " + index, vftable.getOffset(),
                    (int)(interestingSlotOffset / 8L) + 1);
                Function targetFunction = currentProgram.getFunctionManager().getFunctionAt(target);
                if (targetFunction == null) targetFunction = currentProgram.getFunctionManager().getFunctionContaining(target);
                if (targetFunction != null) {
                    out.println("- Target function: `" + targetFunction.getName() + "`");
                    out.println("- Prototype: `" + prototype(targetFunction) + "`");
                    DecompileResults result = decompiler.decompileFunction(targetFunction, 45, monitor);
                    if (result != null && result.decompileCompleted() && result.getDecompiledFunction() != null) {
                        out.println();
                        out.println("~~~c");
                        out.println(result.getDecompiledFunction().getC());
                        out.println("~~~");
                    } else {
                        out.println("- Decompilation unavailable: " +
                            (result == null ? "no result" : result.getErrorMessage()));
                    }
                } else {
                    out.println("- No function body recovered at the slot target.");
                }
                out.println();
                index++;
            }
        } finally {
            decompiler.dispose();
        }
    }

    private String readCString(Address address, int maxBytes) throws Exception {
        StringBuilder builder = new StringBuilder();
        for (int i = 0; i < maxBytes; i++) {
            byte value = currentProgram.getMemory().getByte(address.add(i));
            if (value == 0) break;
            builder.append((char)(value & 0xff));
        }
        return builder.toString();
    }
    private List<Address> dumpConcreteSequenceManagerVtables(PrintWriter out) throws Exception {
        List<Address> primarySlotTargets = new ArrayList<>();
        String decoratedTypeName = ".?AVSequenceManager@VSM@VOCALOID@Yamaha@@";
        byte[] nameBytes = decoratedTypeName.getBytes(StandardCharsets.US_ASCII);
        Address nameAddress = currentProgram.getMemory().findBytes(
            currentProgram.getMinAddress(), currentProgram.getMaxAddress(),
            nameBytes, null, true, monitor);
        out.println("## RTTI-resolved concrete SequenceManager vtables");
        out.println();
        if (nameAddress == null || nameAddress.getOffset() < 0x10L) {
            out.println("- Concrete SequenceManager TypeDescriptor name string was not found.");
            out.println();
            return primarySlotTargets;
        }

        Address typeDescriptor = nameAddress.subtract(0x10L);
        long imageBase = currentProgram.getImageBase().getOffset();
        long typeDescriptorRva = typeDescriptor.getOffset() - imageBase;
        out.println("- Decorated TypeDescriptor name: `" + decoratedTypeName + "`");
        out.println("- TypeDescriptor: `" + typeDescriptor + "`");
        out.println();

        LinkedHashSet<Address> locators = new LinkedHashSet<>();
        for (ghidra.program.model.mem.MemoryBlock block : currentProgram.getMemory().getBlocks()) {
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
        out.println("- Matching x64 Complete Object Locators: " + locators.size());

        LinkedHashMap<Address, Address> vftableLocators = new LinkedHashMap<>();
        for (Address locator : locators) {
            int objectOffset = currentProgram.getMemory().getInt(locator.add(4L));
            out.println("- COL: `" + locator + "` / object offset=0x" + Integer.toHexString(objectOffset));
            for (ghidra.program.model.mem.MemoryBlock block : currentProgram.getMemory().getBlocks()) {
                if (!block.isInitialized() || block.isExecute()) continue;
                Address cursor = block.getStart();
                while (cursor.add(8L).compareTo(block.getEnd()) <= 0) {
                    monitor.checkCancelled();
                    if (currentProgram.getMemory().getLong(cursor) == locator.getOffset()) {
                        vftableLocators.put(cursor.add(8L), locator);
                    }
                    cursor = cursor.add(8L);
                }
            }
        }

        out.println("- Vftable references to those COLs: " + vftableLocators.size());
        out.println();
        int index = 0;
        for (Map.Entry<Address, Address> entry : vftableLocators.entrySet()) {
            monitor.checkCancelled();
            Address vftable = entry.getKey();
            Address locator = entry.getValue();
            int objectOffset = currentProgram.getMemory().getInt(locator.add(4L));
            Address slotAddress = vftable.add(0xa0L);
            if (!currentProgram.getMemory().contains(slotAddress) ||
                !currentProgram.getMemory().contains(slotAddress.add(7L))) continue;
            Address target = toAddr(Long.toHexString(currentProgram.getMemory().getLong(slotAddress)));
            out.println("### Concrete SequenceManager candidate " + index);
            out.println("- Vftable: `" + vftable + "`");
            out.println("- COL object offset: `0x" + Integer.toHexString(objectOffset) + "`");
            out.println("- +0xA0 target: `" + target + "`");
            dumpVtable(out, "Concrete SequenceManager candidate " + index, vftable.getOffset(),
                objectOffset == 0 ? 24 : 21);
            if (objectOffset == 0) primarySlotTargets.add(target);
            index++;
        }
        if (vftableLocators.isEmpty()) {
            out.println("- No concrete SequenceManager vftable reference was recovered.");
        }
        out.println();
        return primarySlotTargets;
    }
    private List<Address> dumpConcreteMidiTrackVtables(PrintWriter out) throws Exception {
        List<Address> slotTargets = new ArrayList<>();
        String decoratedTypeName = ".?AVMidiTrack@VSM@VOCALOID@Yamaha@@";
        byte[] nameBytes = decoratedTypeName.getBytes(StandardCharsets.US_ASCII);
        Address nameAddress = currentProgram.getMemory().findBytes(
            currentProgram.getMinAddress(), currentProgram.getMaxAddress(),
            nameBytes, null, true, monitor);
        out.println("## RTTI-resolved concrete MidiTrack vtables");
        out.println();
        if (nameAddress == null || nameAddress.getOffset() < 0x10L) {
            out.println("- Concrete MidiTrack TypeDescriptor name string was not found.");
            out.println();
            return slotTargets;
        }

        Address typeDescriptor = nameAddress.subtract(0x10L);
        long imageBase = currentProgram.getImageBase().getOffset();
        long typeDescriptorRva = typeDescriptor.getOffset() - imageBase;
        out.println("- Decorated TypeDescriptor name: `" + decoratedTypeName + "`");
        out.println("- TypeDescriptor: `" + typeDescriptor + "`");
        out.println();

        LinkedHashSet<Address> locators = new LinkedHashSet<>();
        for (ghidra.program.model.mem.MemoryBlock block : currentProgram.getMemory().getBlocks()) {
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
        out.println("- Matching x64 Complete Object Locators: " + locators.size());

        LinkedHashSet<Address> vftables = new LinkedHashSet<>();
        for (Address locator : locators) {
            int signature = currentProgram.getMemory().getInt(locator);
            int colOffset = currentProgram.getMemory().getInt(locator.add(4L));
            int cdOffset = currentProgram.getMemory().getInt(locator.add(8L));
            long locatorTypeDescriptorRva = Integer.toUnsignedLong(currentProgram.getMemory().getInt(locator.add(0x0cL)));
            long classDescriptorRva = Integer.toUnsignedLong(currentProgram.getMemory().getInt(locator.add(0x10L)));
            long selfRva = Integer.toUnsignedLong(currentProgram.getMemory().getInt(locator.add(0x14L)));
            out.println("- COL: `" + locator + "` / signature=" + signature +
                " / object offset=0x" + Integer.toHexString(colOffset) +
                " / cdOffset=0x" + Integer.toHexString(cdOffset) +
                " / typeDescRva=0x" + Long.toHexString(typeDescriptorRva) +
                " / classDescRva=0x" + Long.toHexString(classDescriptorRva) +
                " / selfRva=0x" + Long.toHexString(selfRva));
            for (ghidra.program.model.mem.MemoryBlock block : currentProgram.getMemory().getBlocks()) {
                if (!block.isInitialized() || block.isExecute()) continue;
                Address cursor = block.getStart();
                while (cursor.add(8L).compareTo(block.getEnd()) <= 0) {
                    monitor.checkCancelled();
                    if (currentProgram.getMemory().getLong(cursor) == locator.getOffset()) {
                        vftables.add(cursor.add(8L));
                    }
                    cursor = cursor.add(8L);
                }
            }
        }

        out.println("- Vftable references to those COLs: " + vftables.size());
        out.println();
        int index = 0;
        for (Address vftable : vftables) {
            monitor.checkCancelled();
            Address slotAddress = vftable.add(0xc0L);
            if (!currentProgram.getMemory().contains(slotAddress) ||
                !currentProgram.getMemory().contains(slotAddress.add(7L))) continue;
            long rawTarget = currentProgram.getMemory().getLong(slotAddress);
            Address target = toAddr(Long.toHexString(rawTarget));
            int colOffset = 0;
            for (Address locator : locators) {
                if (currentProgram.getMemory().getLong(vftable.subtract(8L)) == locator.getOffset()) {
                    colOffset = currentProgram.getMemory().getInt(locator.add(4L));
                    break;
                }
            }
            out.println("### Concrete MidiTrack candidate " + index);
            out.println("- Vftable: `" + vftable + "`");
            out.println("- COL object offset: `0x" + Integer.toHexString(colOffset) + "`");
            out.println("- +0x38 (public name getter) target: `" +
                toAddr(Long.toHexString(currentProgram.getMemory().getLong(vftable.add(0x38L)))) + "`");
            out.println("- +0x118 (public voiceName getter) target: `" +
                toAddr(Long.toHexString(currentProgram.getMemory().getLong(vftable.add(0x118L)))) + "`");
            out.println("- +0xC0 target: `" + target + "`");
            dumpVtable(out, "Concrete MidiTrack candidate " + index, vftable.getOffset(),
                colOffset == 0 ? 42 : 26);
            slotTargets.add(target);
            index++;
        }
        if (vftables.isEmpty()) {
            out.println("- No concrete MidiTrack vftable reference was recovered from the matching COLs.");
        }
        out.println();
        return slotTargets;
    }
    private void dumpVtableConstructionReferences(PrintWriter out, String className, long rawVtable)
            throws Exception {
        Address vtable = toAddr(Long.toHexString(rawVtable));
        LinkedHashMap<Address, Function> functions = new LinkedHashMap<>();
        ReferenceIterator references =
            currentProgram.getReferenceManager().getReferencesTo(vtable);
        out.println("## References to " + className + " vftable");
        out.println();
        int referenceCount = 0;
        while (references.hasNext() && referenceCount < 120) {
            monitor.checkCancelled();
            Reference reference = references.next();
            Address source = reference.getFromAddress();
            Function function = currentProgram.getFunctionManager().getFunctionContaining(source);
            out.println("- Reference: `" + source + "` [" + reference.getReferenceType() + "]" +
                (function == null ? "" : " in `" + function.getName() + "` at `" +
                    function.getEntryPoint() + "`"));
            if (function != null) functions.put(function.getEntryPoint(), function);
            referenceCount++;
        }
        if (referenceCount == 0) out.println("- No references to this vftable address were recovered.");
        out.println();
        DecompInterface decompiler = new DecompInterface();
        decompiler.setOptions(new DecompileOptions());
        decompiler.openProgram(currentProgram);
        try {
            for (Function function : functions.values()) {
                monitor.checkCancelled();
                out.println("### Vftable reference function " + function.getEntryPoint());
                out.println();
                out.println("- Function: `" + function.getName() + "`");
                out.println("- Prototype: `" + prototype(function) + "`");
                DecompileResults result = decompiler.decompileFunction(function, 45, monitor);
                if (result != null && result.decompileCompleted() &&
                    result.getDecompiledFunction() != null) {
                    out.println();
                    out.println("~~~c");
                    out.println(result.getDecompiledFunction().getC());
                    out.println("~~~");
                } else {
                    out.println("- Decompilation unavailable: " +
                        (result == null ? "no result" : result.getErrorMessage()));
                }
                out.println();
            }
        } finally {
            decompiler.dispose();
        }
    }
    private void dumpDirectCallers(PrintWriter out, long rawTarget, String label, int maxCallers)
            throws Exception {
        Address targetAddress = toAddr(Long.toHexString(rawTarget));
        Function target = currentProgram.getFunctionManager().getFunctionAt(targetAddress);
        if (target == null) target = currentProgram.getFunctionManager().getFunctionContaining(targetAddress);
        out.println("## Direct callers of " + label);
        out.println();
        if (target == null) {
            out.println("- Target function not found at `" + targetAddress + "`.");
            out.println();
            return;
        }
        out.println("- Target: `" + target.getEntryPoint() + "` (`" + target.getName() + "`)");
        LinkedHashMap<Address, Function> callers = new LinkedHashMap<>();
        ReferenceIterator references = currentProgram.getReferenceManager()
            .getReferencesTo(target.getEntryPoint());
        int callsiteCount = 0;
        while (references.hasNext() && callsiteCount < maxCallers) {
            monitor.checkCancelled();
            Reference reference = references.next();
            if (!reference.getReferenceType().isCall()) continue;
            Address callsite = reference.getFromAddress();
            Function caller = currentProgram.getFunctionManager().getFunctionContaining(callsite);
            Instruction instruction = currentProgram.getListing().getInstructionAt(callsite);
            out.println("- Call site: `" + callsite + "` " +
                (instruction == null ? "" : "`" + escape(instruction.toString()) + "`"));
            if (caller != null) {
                callers.put(caller.getEntryPoint(), caller);
                out.println("  in `" + caller.getName() + "` at `" + caller.getEntryPoint() + "`");
            }
            callsiteCount++;
        }
        if (callsiteCount == 0) out.println("- No direct call references recovered.");
        out.println();
        DecompInterface decompiler = new DecompInterface();
        decompiler.setOptions(new DecompileOptions());
        decompiler.openProgram(currentProgram);
        try {
            for (Function caller : callers.values()) {
                monitor.checkCancelled();
                out.println("### Caller " + caller.getEntryPoint() + " / " + caller.getName());
                out.println();
                out.println("- Prototype: `" + prototype(caller) + "`");
                DecompileResults result = decompiler.decompileFunction(caller, 45, monitor);
                if (result != null && result.decompileCompleted() &&
                    result.getDecompiledFunction() != null) {
                    out.println();
                    out.println("~~~c");
                    out.println(result.getDecompiledFunction().getC());
                    out.println("~~~");
                } else {
                    out.println("- Decompilation unavailable: " +
                        (result == null ? "no result" : result.getErrorMessage()));
                }
                out.println();
            }
        } finally {
            decompiler.dispose();
        }
    }
    private void dumpIndirectCallsForVtableSlot(PrintWriter out, long slotOffset, String label,
            int maxCallsites, int maxCallerFunctions) throws Exception {
        out.println("## Indirect callsites matching vtable slot " + label);
        out.println();
        LinkedHashMap<Address, Function> callers = new LinkedHashMap<>();
        int matchCount = 0;
        InstructionIterator instructions = currentProgram.getListing().getInstructions(true);
        while (instructions.hasNext() && matchCount < maxCallsites) {
            monitor.checkCancelled();
            Instruction instruction = instructions.next();
            String mnemonic = instruction.getMnemonicString().toUpperCase();
            if (!mnemonic.startsWith("CALL")) continue;
            String rendered = instruction.toString().toLowerCase();
            String hexOffset = "0x" + Long.toHexString(slotOffset);
            if (!rendered.contains(hexOffset)) continue;
            Function caller = currentProgram.getFunctionManager()
                .getFunctionContaining(instruction.getAddress());
            out.println("- Callsite `" + instruction.getAddress() + "`: `" +
                escape(instruction.toString()) + "`" +
                (caller == null ? "" : " in `" + caller.getName() + "` at `" +
                    caller.getEntryPoint() + "`"));
            if (caller != null && callers.size() < maxCallerFunctions) {
                callers.put(caller.getEntryPoint(), caller);
            }
            matchCount++;
        }
        out.println("- Matching indirect CALL instructions: " + matchCount);
        out.println("- Distinct caller functions retained: " + callers.size());
        out.println();
        DecompInterface decompiler = new DecompInterface();
        decompiler.setOptions(new DecompileOptions());
        decompiler.openProgram(currentProgram);
        try {
            for (Function caller : callers.values()) {
                monitor.checkCancelled();
                out.println("### Candidate caller " + caller.getEntryPoint() + " / " + caller.getName());
                out.println();
                out.println("- Prototype: `" + prototype(caller) + "`");
                out.println("~~~asm");
                printWindow(out, caller, findCallsiteForOffset(caller, slotOffset));
                out.println("~~~");
                DecompileResults result = decompiler.decompileFunction(caller, 45, monitor);
                if (result != null && result.decompileCompleted() &&
                    result.getDecompiledFunction() != null) {
                    out.println();
                    out.println("~~~c");
                    out.println(result.getDecompiledFunction().getC());
                    out.println("~~~");
                } else {
                    out.println("- Decompilation unavailable: " +
                        (result == null ? "no result" : result.getErrorMessage()));
                }
                out.println();
            }
        } finally {
            decompiler.dispose();
        }
    }

    private Address findCallsiteForOffset(Function function, long slotOffset) {
        InstructionIterator instructions = currentProgram.getListing().getInstructions(function.getBody(), true);
        String hexOffset = "0x" + Long.toHexString(slotOffset);
        while (instructions.hasNext()) {
            Instruction instruction = instructions.next();
            if (instruction.getMnemonicString().toUpperCase().startsWith("CALL") &&
                instruction.toString().toLowerCase().contains(hexOffset)) {
                return instruction.getAddress();
            }
        }
        return function.getEntryPoint();
    }
    private void dumpSelectedVtableMethods(PrintWriter out, String name,
            long rawAddress, int[] slots) throws Exception {
        Address table = toAddr(Long.toHexString(rawAddress));
        LinkedHashMap<Address, Function> functions = new LinkedHashMap<>();
        for (int slot : slots) {
            monitor.checkCancelled();
            Address slotAddress = table.add((long)slot * 8L);
            Address target = toAddr(Long.toHexString(currentProgram.getMemory().getLong(slotAddress)));
            Function function = currentProgram.getFunctionManager().getFunctionAt(target);
            if (function == null) {
                function = currentProgram.getFunctionManager().getFunctionContaining(target);
            }
            if (function != null) {
                functions.put(function.getEntryPoint(), function);
            }
            out.println("## " + name + " slot " + slot + " (+0x" +
                Long.toHexString((long)slot * 8L) + ")");
            out.println("- Vtable: `" + table + "`");
            out.println("- Target: `" + target + "`");
            if (function == null) {
                out.println("- Target function is unresolved.");
                out.println();
            } else {
                out.println("- Function: `" + function.getName() + "`");
                out.println("- Prototype: `" + prototype(function) + "`");
                DecompInterface decompiler = new DecompInterface();
                decompiler.setOptions(new DecompileOptions());
                decompiler.openProgram(currentProgram);
                try {
                    DecompileResults result = decompiler.decompileFunction(function, 45, monitor);
                    if (result != null && result.decompileCompleted() &&
                        result.getDecompiledFunction() != null) {
                        out.println();
                        out.println("~~~c");
                        out.println(result.getDecompiledFunction().getC());
                        out.println("~~~");
                    } else {
                        out.println("- Decompilation unavailable: " +
                            (result == null ? "no result" : result.getErrorMessage()));
                    }
                } finally {
                    decompiler.dispose();
                }
                out.println();
            }
        }
    }

    private void dumpFunctionInstructionListing(PrintWriter out, long rawAddress,
            String label, int maxInstructions) throws Exception {
        Address address = toAddr(Long.toHexString(rawAddress));
        Function function = currentProgram.getFunctionManager().getFunctionAt(address);
        if (function == null) {
            function = currentProgram.getFunctionManager().getFunctionContaining(address);
        }
        out.println("## Instruction listing: " + label);
        out.println();
        if (function == null) {
            out.println("- No function recovered at " + address + ".");
            out.println();
            return;
        }
        out.println("- Function: " + function.getName() + " at " + function.getEntryPoint());
        out.println("- Prototype: " + prototype(function));
        InstructionIterator instructions =
            currentProgram.getListing().getInstructions(function.getBody(), true);
        int count = 0;
        while (instructions.hasNext() && count < maxInstructions) {
            monitor.checkCancelled();
            Instruction instruction = instructions.next();
            out.println(instruction.getAddress() + "  " + instruction.toString());
            count++;
        }
        out.println("- Instructions emitted: " + count);
        out.println();
    }

    private void dumpVtableFunctionBodies(PrintWriter out, String name, long rawAddress, int slots)
            throws Exception {
        Address table = toAddr(Long.toHexString(rawAddress));
        LinkedHashMap<Address, Function> functions = new LinkedHashMap<>();
        for (int slot = 0; slot < slots; slot++) {
            monitor.checkCancelled();
            Address target = toAddr(Long.toHexString(currentProgram.getMemory().getLong(table.add((long) slot * 8L))));
            Function function = currentProgram.getFunctionManager().getFunctionAt(target);
            if (function == null) function = currentProgram.getFunctionManager().getFunctionContaining(target);
            if (function != null) functions.put(function.getEntryPoint(), function);
        }
        out.println("## Decompilation of " + name + " vtable methods");
        out.println();
        DecompInterface decompiler = new DecompInterface();
        decompiler.setOptions(new DecompileOptions());
        decompiler.openProgram(currentProgram);
        try {
            for (Function function : functions.values()) {
                monitor.checkCancelled();
                out.println("### " + function.getName() + " at " + function.getEntryPoint());
                out.println();
                out.println("- Prototype: `" + prototype(function) + "`");
                out.println("- Body bytes: " + function.getBody().getNumAddresses());
                DecompileResults result = decompiler.decompileFunction(function, 30, monitor);
                if (result != null && result.decompileCompleted() &&
                    result.getDecompiledFunction() != null) {
                    out.println();
                    out.println("~~~c");
                    out.println(result.getDecompiledFunction().getC());
                    out.println("~~~");
                } else {
                    out.println("- Decompilation unavailable: " +
                        (result == null ? "no result" : result.getErrorMessage()));
                }
                out.println();
            }
        } finally {
            decompiler.dispose();
        }
    }
    private void dumpVtable(PrintWriter out, String name, long rawAddress, int slots)
            throws Exception {
        Address table = toAddr(Long.toHexString(rawAddress));
        out.println("### " + name);
        out.println();
        out.println("- Vftable: `" + table + "`");
        out.println();
        out.println("| Slot | This offset | Target | Function | Bytes |");
        out.println("|---:|---:|---:|---|---:|");
        for (int slot = 0; slot < slots; slot++) {
            monitor.checkCancelled();
            Address entry = table.add((long) slot * 8L);
            long rawTarget = currentProgram.getMemory().getLong(entry);
            Address target = toAddr(Long.toHexString(rawTarget));
            Function function = currentProgram.getFunctionManager().getFunctionAt(target);
            out.printf("| %d | +0x%x | `%s` | %s | %s |%n",
                slot, slot * 8, target,
                function == null ? "<not resolved>" : escape(function.getName()),
                function == null ? "-" : Long.toString(function.getBody().getNumAddresses()));
        }
        out.println();
    }

    private Symbol findPrimarySymbol(String name) {
        SymbolIterator iterator = currentProgram.getSymbolTable().getAllSymbols(true);
        while (iterator.hasNext()) {
            Symbol symbol = iterator.next();
            if (name.equals(symbol.getName())) return symbol;
        }
        return null;
    }

    private String prototype(Function function) {
        StringBuilder builder = new StringBuilder(function.getReturnType().getDisplayName())
            .append(" ").append(function.getName()).append("(");
        ghidra.program.model.listing.Parameter[] parameters = function.getParameters();
        for (int index = 0; index < parameters.length; index++) {
            if (index > 0) builder.append(", ");
            builder.append(parameters[index].getDataType().getDisplayName())
                .append(" ").append(parameters[index].getName());
        }
        if (function.hasVarArgs()) {
            if (parameters.length > 0) builder.append(", ");
            builder.append("...");
        }
        return builder.append(")").toString();
    }

    private void printWindow(PrintWriter out, Function caller, Address target) {
        InstructionIterator instructions =
            currentProgram.getListing().getInstructions(caller.getBody(), true);
        ArrayDeque<Instruction> previous = new ArrayDeque<>();
        while (instructions.hasNext()) {
            Instruction instruction = instructions.next();
            if (instruction.getAddress().equals(target)) {
                for (Instruction prior : previous) {
                    out.println(prior.getAddress() + "  " + prior.toString());
                }
                out.println(target + "  " + instruction.toString());
                return;
            }
            previous.addLast(instruction);
            while (previous.size() > WINDOW_BEFORE) previous.removeFirst();
        }
        out.println("Callsite address was not present in the caller body.");
    }

    private String escape(String value) {
        return value.replace("|", "\\|").replace("\n", " ");
    }
}
