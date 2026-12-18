// Trace the concrete object owning the selector-2/4 provider interface.
// Static Ghidra analysis only; no VSM/S5API code is executed.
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
import java.io.File;
import java.io.PrintWriter;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.LinkedHashMap;
import java.util.Map;

public class ExportVsmProviderOwner extends GhidraScript {
    private static final String[] SEEDS = {
        "18007b7c0", "180147f00", "18012cab0",
        "180126840", "180130520", "180130260",
        "180129130", "180129470", "1801291a0", "180129290",
        "1801292b0", "1801292c0", "1801292d0", "180129310", "180129320",
        "18012c7a0", "18012cb80", "18012cdc0",
        "180128b50", "18012cf10", "18012d0f0", "18012d110",
        "18012d220", "18012d380", "18012d590", "180123ba0",
        "18012ae80", "18012d8a0", "18012d8b0", "18012edc0",
        "180012da0", "180014e30", "18005ac00", "180012300",
        "180012510", "180143f00", "1801306f0",
        "180014750", "180014690", "1800129c0", "1800139d0",
        "180013d20", "180012700",
        "18019a9b0", "180172190", "1801712a0",
        "18019ab70", "180175dc0", "18016eb90",
        "18017f3e0", "180176200", "18000dfd0",
        "1801761d0", "180176270", "18019b000", "18019b2a0",
        "1801472a0", "180147400", "18012cf10"
    };
    private static final String PROVIDER_VFTABLE = "1802e0b08";

    @Override
    public void run() throws Exception {
        String[] args = getScriptArgs();
        if (args.length < 1) {
            throw new IllegalArgumentException(
                "Usage: ExportVsmProviderOwner.java <output.md>");
        }
        File output = new File(args[0]);
        if (output.getParentFile() != null) output.getParentFile().mkdirs();

        LinkedHashMap<Address, Function> functions = new LinkedHashMap<>();
        for (String seed : SEEDS) {
            Function f = functionAt(seed);
            if (f != null) functions.put(f.getEntryPoint(), f);
        }

        Address vftable = toAddr(PROVIDER_VFTABLE);
        long locatorPointer = currentProgram.getMemory().getLong(vftable.subtract(8));
        Address locator = toAddr(locatorPointer);
        LinkedHashMap<Address, String> methodOwnerVftables =
            findVftablesContaining(toAddr("18012cab0"));
        for (Address ownerTable : methodOwnerVftables.keySet()) {
            ReferenceIterator ownerRefs = currentProgram.getReferenceManager()
                .getReferencesTo(ownerTable);
            while (ownerRefs.hasNext()) {
                Reference ref = ownerRefs.next();
                Function ownerFunction = currentProgram.getFunctionManager()
                    .getFunctionContaining(ref.getFromAddress());
                if (ownerFunction != null) {
                    functions.put(ownerFunction.getEntryPoint(), ownerFunction);
                }
            }
        }

        try (PrintWriter out = new PrintWriter(Files.newBufferedWriter(
                output.toPath(), StandardCharsets.UTF_8))) {
            out.println("# VSM selector provider concrete-owner trace");
            out.println();
            out.println("> Static Ghidra analysis of the supplied Windows AMD64 VSM.dll. No target code is executed.");
            out.println();
            out.println("- Program: `" + currentProgram.getName() + "`");
            out.println("- Image base: `" + currentProgram.getImageBase() + "`");
            out.println("- Candidate vftable: `" + vftable + "`");
            out.println();

            out.println("## MSVC RTTI locator");
            out.println();
            out.println("The address immediately preceding the vftable is inspected as the Complete Object Locator. The report retains raw fields if the structure is not recognized.");
            out.println();
            try {
                int signature = currentProgram.getMemory().getInt(locator);
                int offset = currentProgram.getMemory().getInt(locator.add(4));
                int cdOffset = currentProgram.getMemory().getInt(locator.add(8));
                int typeDescriptorRva = currentProgram.getMemory().getInt(locator.add(12));
                int classDescriptorRva = currentProgram.getMemory().getInt(locator.add(16));
                int selfRva = currentProgram.getMemory().getInt(locator.add(20));
                out.println("| Field | Value |");
                out.println("|---|---:|");
                out.println("| vftable[-1] COL pointer | `0x" + Long.toHexString(locatorPointer) + "` |");
            out.println("| COL address | `" + locator + "` |");
                out.println("| signature | `0x" + Integer.toHexString(signature) + "` |");
                out.println("| offset | " + offset + " |");
                out.println("| cdOffset | " + cdOffset + " |");
                out.println("| typeDescriptor RVA | `0x" + Integer.toHexString(typeDescriptorRva) + "` |");
                out.println("| classDescriptor RVA | `0x" + Integer.toHexString(classDescriptorRva) + "` |");
                out.println("| self RVA | `0x" + Integer.toHexString(selfRva) + "` |");
                if (signature == 1 && selfRva != 0) {
                    Address typeDescriptor = currentProgram.getImageBase().add(
                        Integer.toUnsignedLong(typeDescriptorRva));
                    out.println();
                    out.println("- TypeDescriptor address: `" + typeDescriptor + "`");
                    out.println("- RTTI decorated type: `" + escape(readCString(typeDescriptor.add(0x10), 512)) + "`");
                }
            } catch (Exception ex) {
                out.println("Unable to decode COL: " + escape(ex.toString()));
            }
            out.println();

            out.println("## Candidate vftable slot targets");
            out.println();
            out.println("| Offset | Target | Function |");
            out.println("|---:|---:|---|");
            for (long offset : new long[] {0x150, 0x158, 0x160, 0x168, 0x170, 0x178, 0x180, 0x188, 0x190, 0x198}) {
                try {
                    long pointer = currentProgram.getMemory().getLong(vftable.add(offset));
                    if (pointer == 0L) continue;
                    Address target = toAddr(pointer);
                    Function f = currentProgram.getFunctionManager().getFunctionAt(target);
                    if (f == null) f = currentProgram.getFunctionManager().getFunctionContaining(target);
                    out.printf("| `+0x%x` | `%s` | %s |%n", offset, target,
                        f == null ? "unresolved" : "`" + escape(f.getName()) + "`");
                } catch (Exception ex) {
                    out.printf("| `+0x%x` | - | unreadable: %s |%n", offset, escape(ex.toString()));
                }
            }
            out.println();

            out.println("## References to the candidate vftable");
            out.println();
            out.println("| Reference from | Owner function | Instruction |");
            out.println("|---:|---|---|");
            ReferenceIterator references = currentProgram.getReferenceManager()
                .getReferencesTo(vftable);
            int refCount = 0;
            while (references.hasNext() && refCount < 100) {
                monitor.checkCancelled();
                Reference ref = references.next();
                Function owner = currentProgram.getFunctionManager()
                    .getFunctionContaining(ref.getFromAddress());
                Instruction instruction = currentProgram.getListing().getInstructionAt(ref.getFromAddress());
                out.printf("| `%s` | %s | `%s` |%n", ref.getFromAddress(),
                    owner == null ? "unknown" : "`" + escape(owner.getName()) + "`",
                    instruction == null ? "-" : escape(instruction.toString()));
                refCount++;
            }
            if (refCount == 0) out.println("| - | no references recovered |");
            out.println();

            DecompInterface decompiler = new DecompInterface();
            decompiler.setOptions(new DecompileOptions());
            decompiler.openProgram(currentProgram);
            try {
    
            out.println("## Vftables containing FUN_18012CAB0");
            out.println();
            out.println("The target method is searched only within the first 0x200 bytes of each named vftable. This bounds the scan to a realistic slot region and avoids matching unrelated function pointers in neighboring read-only data. A result is still only a class-level candidate until its owning instance is connected to the +0x90 field.");
            out.println();
            out.println("| Vftable symbol | Address | Method offset | RTTI type |");
            out.println("|---|---:|---:|---|");
            for (Map.Entry<Address, String> entry : methodOwnerVftables.entrySet()) {
                out.printf("| `%s` | `%s` | `%s` | `%s` |%n",
                    escape(entry.getValue()),
                    entry.getKey(),
                    findMethodOffset(entry.getKey(), toAddr("18012cab0")),
                    escape(readRttiName(entry.getKey())));
            }
            if (methodOwnerVftables.isEmpty()) {
                out.println("| - | - | - | no named vftable contains the method pointer |");
            }
            out.println();
            for (Map.Entry<Address, String> entry : methodOwnerVftables.entrySet()) {
                out.println("### References to `" + escape(entry.getValue()) +
                    "` at `" + entry.getKey() + "`");
                out.println();
                out.println("| Reference from | Owner function | Instruction |");
                out.println("|---:|---|---|");
                ReferenceIterator refs = currentProgram.getReferenceManager()
                    .getReferencesTo(entry.getKey());
                int count = 0;
                while (refs.hasNext() && count < 100) {
                    monitor.checkCancelled();
                    Reference ref = refs.next();
                    Function owner = currentProgram.getFunctionManager()
                        .getFunctionContaining(ref.getFromAddress());
                    Instruction instruction =
                        currentProgram.getListing().getInstructionAt(ref.getFromAddress());
                    out.printf("| `%s` | %s | `%s` |%n",
                        ref.getFromAddress(),
                        owner == null ? "unknown" : "`" + escape(owner.getName()) + "`",
                        instruction == null ? "-" : escape(instruction.toString()));
                    count++;
                }
                if (count == 0) out.println("| - | no references recovered | - |");
                out.println();
            }

            out.println("## Target, owning-class, and constructor decompilations");
                out.println();
                for (Map.Entry<Address, Function> entry : functions.entrySet()) {
                    monitor.checkCancelled();
                    Function f = entry.getValue();
                    out.println("### " + f.getName() + " at `" + f.getEntryPoint() + "`");
                    out.println();
                    out.println("- Prototype: `" + f.getReturnType().getDisplayName() +
                        " " + f.getName() + "(" + parameters(f) + ")`");
                    DecompileResults result = decompiler.decompileFunction(f, 90, monitor);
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



            out.println("## RTTI probe for callback-table start candidates");
            out.println();
            out.println("The function-pointer run around 0x180363818 has not yet been proven to be a vtable. This expanded probe checks earlier eight-byte-aligned candidate starts as well as the previously tested 0x180363820 range; it decodes a TypeDescriptor only when the preceding MSVC Complete Object Locator signature is valid.");
            out.println();
            out.println("| Candidate start | preceding qword | COL signature | RTTI type |");
            out.println("|---:|---:|---:|---|");
            for (String candidateHex : new String[] {
                    "1803637f8", "180363800", "180363808", "180363810",
                    "180363818", "180363820", "180363828", "180363830",
                    "180363838", "180363840", "180363848", "180363850",
                    "180363858", "180363860", "1803638e8"
            }) {
                try {
                    Address candidate = toAddr(candidateHex);
                    long colPointer = currentProgram.getMemory().getLong(candidate.subtract(8));
                    Address col = toAddr(colPointer);
                    int signature = currentProgram.getMemory().getInt(col);
                    String rtti = signature == 1 ? readRttiName(candidate) :
                        "not an MSVC x64 COL (signature 0x" +
                        Integer.toHexString(signature) + ")";
                    out.printf("| `%s` | `0x%016x` | `0x%x` | %s |%n",
                        candidate, colPointer, signature, escape(rtti));
                } catch (Exception ex) {
                    out.printf("| `%s` | - | - | probe failed: %s |%n",
                        candidateHex, escape(ex.getClass().getSimpleName()));
                }
            }
            out.println();

            out.println("## Contiguous callback function-pointer block around FUN_18012CAB0");
            out.println();
            out.println("The function pointer at 0x180363868 is located inside a contiguous .rdata run of code addresses. The rows include the immediately preceding function pointer at 0x180363818 so that a possible earlier table boundary is not silently excluded. Target-function xref counts are separate from references to the slot addresses, which are shown in the pointer-neighborhood section.");
            out.println();
            out.println("| Slot address | Raw pointer | Resolved function | Slot xrefs |");
            out.println("|---:|---:|---|---:|");
            Address callbackTableStart = toAddr("180363818");
            Address callbackTableEnd = toAddr("1803638d8");
            int callbackSlots = 0;
            for (Address slot = callbackTableStart; slot.compareTo(callbackTableEnd) <= 0;
                    slot = slot.add(8)) {
                try {
                    long pointer = currentProgram.getMemory().getLong(slot);
                    Address target = toAddr(pointer);
                    Function targetFunction = currentProgram.getFunctionManager()
                        .getFunctionAt(target);
                    if (targetFunction == null) {
                        targetFunction = currentProgram.getFunctionManager()
                            .getFunctionContaining(target);
                    }
                    int xrefCount = 0;
                    ReferenceIterator slotRefs =
                        currentProgram.getReferenceManager().getReferencesTo(target);
                    while (slotRefs.hasNext()) {
                        slotRefs.next();
                        xrefCount++;
                    }
                    out.printf("| `%s` | `0x%016x` | %s | %d |%n",
                        slot, pointer,
                        targetFunction == null ? "unresolved" :
                            "`" + escape(targetFunction.getName()) + "`",
                        xrefCount);
                    callbackSlots++;
                } catch (Exception ex) {
                    out.printf("| `%s` | unreadable | - | - |%n", slot);
                }
            }
            out.println();
            out.println("Slots enumerated: " + callbackSlots);
            out.println();

            out.println("## All references to FUN_18012CAB0");
            out.println();
            out.println("| Reference from | Type | Owner function | Instruction |");
            out.println("|---:|---|---|---|");
            ReferenceIterator allTargetReferences = currentProgram.getReferenceManager()
                .getReferencesTo(toAddr("18012cab0"));
            int referenceCount = 0;
            while (allTargetReferences.hasNext() && referenceCount < 200) {
                Reference ref = allTargetReferences.next();
                Function owner = currentProgram.getFunctionManager()
                    .getFunctionContaining(ref.getFromAddress());
                Instruction instruction =
                    currentProgram.getListing().getInstructionAt(ref.getFromAddress());
                out.printf("| `%s` | %s | %s | `%s` |%n",
                    ref.getFromAddress(),
                    escape(ref.getReferenceType().toString()),
                    owner == null ? "unknown" : "`" + escape(owner.getName()) + "`",
                    instruction == null ? "-" : escape(instruction.toString()));
                referenceCount++;
            }
            if (referenceCount == 0) {
                out.println("| - | no references recovered | - | - |");
            }
            out.println();



            out.println("## All symbols containing CVSVsqObject");
            out.println();
            out.println("| Symbol | Address | Symbol type |");
            out.println("|---|---:|---|");
            ghidra.program.model.symbol.SymbolIterator cvsvqSymbols =
                currentProgram.getSymbolTable().getAllSymbols(true);
            int cvsvqSymbolCount = 0;
            while (cvsvqSymbols.hasNext()) {
                monitor.checkCancelled();
                Symbol symbol = cvsvqSymbols.next();
                if (symbol.getName() == null ||
                    !symbol.getName().contains("CVSVsqObject")) continue;
                out.printf("| `%s` | `%s` | %s |%n",
                    escape(symbol.getName()), symbol.getAddress(),
                    escape(symbol.getSymbolType().toString()));
                cvsvqSymbolCount++;
            }
            if (cvsvqSymbolCount == 0) {
                out.println("| no symbol names containing CVSVsqObject | - | - |");
            }
            out.println();
            out.println("Symbols found: " + cvsvqSymbolCount);
            out.println();

            out.println("## ScoreElement RTTI and vftable symbols");
            out.println();
            out.println("| Symbol | Address | Symbol type |");
            out.println("|---|---:|---|");
            ghidra.program.model.symbol.SymbolIterator scoreSymbols =
                currentProgram.getSymbolTable().getAllSymbols(true);
            int scoreSymbolCount = 0;
            while (scoreSymbols.hasNext()) {
                monitor.checkCancelled();
                Symbol symbol = scoreSymbols.next();
                String name = symbol.getName();
                if (name == null || !name.contains("ScoreElement")) continue;
                out.printf("| `%s` | `%s` | %s |%n",
                    escape(name), symbol.getAddress(),
                    escape(symbol.getSymbolType().toString()));
                scoreSymbolCount++;
            }
            if (scoreSymbolCount == 0) {
                out.println("| no symbol names containing ScoreElement | - | - |");
            }
            out.println();
            out.println("Symbols found: " + scoreSymbolCount);
            out.println();
            out.println("For each named ScoreElement vftable symbol, the relevant selector-interface slots and nearby targets are checked here:");
            out.println();
            out.println("| Vftable symbol | Address | Slot | Raw target | Resolved function |");
            out.println("|---|---:|---:|---:|---|");
            ghidra.program.model.symbol.SymbolIterator scoreTables =
                currentProgram.getSymbolTable().getAllSymbols(true);
            int scoreTableCount = 0;
            while (scoreTables.hasNext()) {
                monitor.checkCancelled();
                Symbol symbol = scoreTables.next();
                String name = symbol.getName();
                if (name == null || !name.contains("ScoreElement") ||
                    !(name.startsWith("??_7") || name.toLowerCase().contains("vftable") ||
                      name.toLowerCase().contains("vtable"))) continue;
                Address table = symbol.getAddress();
                scoreTableCount++;
                for (long slotOffset : new long[] {0x150, 0x158, 0x160, 0x168, 0x170, 0x188}) {
                    try {
                        long pointer = currentProgram.getMemory().getLong(table.add(slotOffset));
                        Address target = toAddr(pointer);
                        Function targetFunction = currentProgram.getFunctionManager()
                            .getFunctionAt(target);
                        if (targetFunction == null) {
                            targetFunction = currentProgram.getFunctionManager()
                                .getFunctionContaining(target);
                        }
                        out.printf("| `%s` | `%s` | `+0x%x` | `0x%016x` | %s |%n",
                            escape(name), table, slotOffset, pointer,
                            targetFunction == null ? "unresolved" :
                                "`" + escape(targetFunction.getName()) + "`");
                    } catch (Exception ex) {
                        out.printf("| `%s` | `%s` | `+0x%x` | - | unreadable |%n",
                            escape(name), table, slotOffset);
                    }
                }
            }
            if (scoreTableCount == 0) {
                out.println("| no named ScoreElement vftable found | - | - | - | - |");
            }
            out.println();
            out.println("ScoreElement vftables found: " + scoreTableCount);
            out.println();

            out.println("## Sequence and ScoreList RTTI/vftable symbols");
            out.println();
            out.println("| Symbol | Address | Symbol type |");
            out.println("|---|---:|---|");
            ghidra.program.model.symbol.SymbolIterator sequenceSymbols =
                currentProgram.getSymbolTable().getAllSymbols(true);
            int sequenceSymbolCount = 0;
            while (sequenceSymbols.hasNext()) {
                monitor.checkCancelled();
                Symbol symbol = sequenceSymbols.next();
                String name = symbol.getName();
                if (name == null ||
                    !(name.contains("ISequence") || name.contains("Sequence") ||
                      name.contains("ScoreList"))) continue;
                out.printf("| `%s` | `%s` | %s |%n",
                    escape(name), symbol.getAddress(),
                    escape(symbol.getSymbolType().toString()));
                sequenceSymbolCount++;
            }
            if (sequenceSymbolCount == 0) {
                out.println("| no Sequence/ScoreList symbols recovered | - | - |");
            }
            out.println();
            out.println("Symbols found: " + sequenceSymbolCount);
            out.println();
            out.println("Named Sequence/ScoreList vftable slot candidates:");
            out.println();
            out.println("| Vftable symbol | Address | Slot | Raw target | Resolved function |");
            out.println("|---|---:|---:|---:|---|");
            ghidra.program.model.symbol.SymbolIterator sequenceTables =
                currentProgram.getSymbolTable().getAllSymbols(true);
            int sequenceTableCount = 0;
            while (sequenceTables.hasNext()) {
                monitor.checkCancelled();
                Symbol symbol = sequenceTables.next();
                String name = symbol.getName();
                if (name == null ||
                    !(name.contains("ISequence") || name.contains("Sequence") ||
                      name.contains("ScoreList")) ||
                    !(name.startsWith("??_7") || name.toLowerCase().contains("vftable") ||
                      name.toLowerCase().contains("vtable"))) continue;
                Address table = symbol.getAddress();
                sequenceTableCount++;
                for (long slotOffset : new long[] {0x20, 0x38, 0x40, 0x48, 0x50,
                        0x60, 0x78, 0x80, 0x90, 0x130, 0x138, 0x140,
                        0x150, 0x158, 0x168, 0x188}) {
                    try {
                        long pointer = currentProgram.getMemory().getLong(table.add(slotOffset));
                        Address target = toAddr(pointer);
                        Function targetFunction = currentProgram.getFunctionManager()
                            .getFunctionAt(target);
                        if (targetFunction == null) {
                            targetFunction = currentProgram.getFunctionManager()
                                .getFunctionContaining(target);
                        }
                        out.printf("| `%s` | `%s` | `+0x%x` | `0x%016x` | %s |%n",
                            escape(name), table, slotOffset, pointer,
                            targetFunction == null ? "unresolved" :
                                "`" + escape(targetFunction.getName()) + "`");
                    } catch (Exception ex) {
                        out.printf("| `%s` | `%s` | `+0x%x` | - | unreadable |%n",
                            escape(name), table, slotOffset);
                    }
                }
            }
            if (sequenceTableCount == 0) {
                out.println("| no named Sequence/ScoreList vftable found | - | - | - | - |");
            }
            out.println();
            out.println("Sequence/ScoreList vftables found: " + sequenceTableCount);
            out.println();

            out.println("## CVSVsqObject vftable methods used by CVSMixer");
            out.println();
            out.println("CVSMixer forwards several of its virtual calls through the nested CVSVsqObject stored at object +0x10. This table resolves the implementation targets for the inner-object slots used by those wrappers.");
            out.println();
            out.println("| Vftable symbol | Address | Slot | Target | Function |");
            out.println("|---|---:|---:|---:|---|");
            ghidra.program.model.symbol.SymbolIterator innerSymbols =
                currentProgram.getSymbolTable().getAllSymbols(true);
            int innerTableCount = 0;
            while (innerSymbols.hasNext()) {
                monitor.checkCancelled();
                Symbol innerSymbol = innerSymbols.next();
                String innerName = innerSymbol.getName();
                if (innerName == null ||
                    !innerName.contains("CVSVsqObject")) continue;
                Address innerTable = innerSymbol.getAddress();
                innerTableCount++;
                for (long slotOffset : new long[] {0x28, 0x30, 0x38, 0x40, 0x48, 0x68, 0x70}) {
                    try {
                        long pointer = currentProgram.getMemory()
                            .getLong(innerTable.add(slotOffset));
                        if (pointer == 0L) continue;
                        Address target = toAddr(pointer);
                        Function targetFunction = currentProgram.getFunctionManager()
                            .getFunctionAt(target);
                        if (targetFunction == null) {
                            targetFunction = currentProgram.getFunctionManager()
                                .getFunctionContaining(target);
                        }
                        out.printf("| `%s` | `%s` | `+0x%x` | `%s` | %s |%n",
                            escape(innerName), innerTable, slotOffset, target,
                            targetFunction == null ? "unresolved" :
                                "`" + escape(targetFunction.getName()) + "`");
                    } catch (Exception ex) {
                        out.printf("| `%s` | `%s` | `+0x%x` | - | unreadable |%n",
                            escape(innerName), innerTable, slotOffset);
                    }
                }
            }
            if (innerTableCount == 0) {
                out.println("| no named CVSVsqObject vftable symbol was recovered | - | - | - | - |");
            }
            out.println();

            out.println("## Direct callers of FUN_18012CAB0");
            out.println();
            out.println("| Caller | Call site |");
            out.println("|---|---:|");
            ReferenceIterator callers = currentProgram.getReferenceManager()
                .getReferencesTo(toAddr("18012cab0"));
            int callerCount = 0;
            while (callers.hasNext() && callerCount < 100) {
                Reference ref = callers.next();
                if (!ref.getReferenceType().isCall()) continue;
                Function owner = currentProgram.getFunctionManager()
                    .getFunctionContaining(ref.getFromAddress());
                out.printf("| %s | `%s` |%n",
                    owner == null ? "unknown" : "`" + escape(owner.getName()) + "`",
                    ref.getFromAddress());
                callerCount++;
            }
            if (callerCount == 0) out.println("| no direct calls recovered | - |");
            out.println();


            out.println("## Data-reference neighborhoods for FUN_18012CAB0");
            out.println();
            ReferenceIterator callbackDataRefs = currentProgram.getReferenceManager()
                .getReferencesTo(toAddr("18012cab0"));
            int callbackDataRefCount = 0;
            while (callbackDataRefs.hasNext() && callbackDataRefCount < 20) {
                Reference ref = callbackDataRefs.next();
                if (ref.getReferenceType().isCall()) continue;
                printPointerNeighborhood(out, ref.getFromAddress());
                callbackDataRefCount++;
            }
            if (callbackDataRefCount == 0) {
                out.println("No non-call data references recovered.");
                out.println();
            }

            out.println("## Direct callers of FUN_18007B7C0");
            out.println();
            out.println("| Caller | Call site |");
            out.println("|---|---:|");
            ReferenceIterator providerCallers = currentProgram.getReferenceManager()
                .getReferencesTo(toAddr("18007b7c0"));
            int providerCallerCount = 0;
            while (providerCallers.hasNext() && providerCallerCount < 100) {
                Reference ref = providerCallers.next();
                if (!ref.getReferenceType().isCall()) continue;
                Function owner = currentProgram.getFunctionManager()
                    .getFunctionContaining(ref.getFromAddress());
                out.printf("| %s | `%s` |%n",
                    owner == null ? "unknown" : "`" + escape(owner.getName()) + "`",
                    ref.getFromAddress());
                providerCallerCount++;
            }
            if (providerCallerCount == 0) out.println("| no direct calls recovered | - |");
            out.println();

            out.println("## Provider-field helper references");
            out.println();
            out.println("The adjacent methods FUN_18012C7A0 and FUN_18012CB80 both pass the address param_1 + 0x90 to helper routines. This section enumerates all recovered references to the helper targets so their callers can be traced to the field's owner and initialization path.");
            out.println();
            out.println("| Helper | Reference from | Type | Owner function | Instruction |");
            out.println("|---|---:|---|---|---|");
            for (String helperHex : new String[] {"1801472a0", "180147400"}) {
                Address helper = toAddr(helperHex);
                ReferenceIterator refs = currentProgram.getReferenceManager().getReferencesTo(helper);
                int emitted = 0;
                while (refs.hasNext() && emitted < 100) {
                    Reference ref = refs.next();
                    Function owner = currentProgram.getFunctionManager()
                        .getFunctionContaining(ref.getFromAddress());
                    Instruction instruction =
                        currentProgram.getListing().getInstructionAt(ref.getFromAddress());
                    out.printf("| `%s` | `%s` | %s | %s | `%s` |%n",
                        helper,
                        ref.getFromAddress(),
                        escape(ref.getReferenceType().toString()),
                        owner == null ? "unknown" : "`" + escape(owner.getName()) + "`",
                        instruction == null ? "-" : escape(instruction.toString()));
                    emitted++;
                }
                if (emitted == 0) {
                    out.printf("| `%s` | - | no references recovered | - | - |%n", helper);
                }
            }
            out.println();

            out.println("## Scope and conclusion limits");
            out.println();
            out.println("- A vftable reference proves that a function or data initializer refers to that table; it does not by itself identify the object passed at runtime.");
            out.println("- Constructor stores must be followed to the +0x90 provider field before assigning this vftable to the selector provider.");
            out.println("- The Panpot default-value routine is reported as a slot implementation only; no property meaning is inferred from its symbol name.");
            out.println("- Static analysis only; no vendor code is executed.");
        }
        println("VSM selector provider owner report written: " + output.getAbsolutePath());
    }



    private void printPointerNeighborhood(PrintWriter out, Address referenceAddress)
            throws Exception {
        ghidra.program.model.mem.MemoryBlock block =
            currentProgram.getMemory().getBlock(referenceAddress);
        out.println("### Pointer neighborhood at `" + referenceAddress + "`");
        out.println();
        out.println("- Memory block: " +
            (block == null ? "unmapped" : "`" + escape(block.getName()) + "`"));
        out.println();
        out.println("| Relative offset | Address | Raw qword | Resolved target |");
        out.println("|---:|---:|---:|---|");
        for (long delta = -0x50; delta <= 0x80; delta += 8) {
            try {
                Address slot = referenceAddress.add(delta);
                long value = currentProgram.getMemory().getLong(slot);
                String targetName = "not a module function";
                if (value != 0L && value >= currentProgram.getImageBase().getOffset() &&
                        value < currentProgram.getMaxAddress().getOffset()) {
                    Address target = toAddr(value);
                    Function f = currentProgram.getFunctionManager().getFunctionAt(target);
                    if (f == null) {
                        f = currentProgram.getFunctionManager().getFunctionContaining(target);
                    }
                    if (f != null) {
                        targetName = "`" + escape(f.getName()) + "`";
                    } else {
                        Symbol symbol = currentProgram.getSymbolTable().getPrimarySymbol(target);
                        if (symbol != null) targetName = "`" + escape(symbol.getName()) + "`";
                    }
                }
                out.printf("| %+d | `%s` | `0x%016x` | %s |%n",
                    delta, slot, value, targetName);
            } catch (Exception ex) {
                out.printf("| %+d | - | - | unreadable: %s |%n",
                    delta, escape(ex.getClass().getSimpleName()));
            }
        }
        out.println();
        out.println("#### References to neighborhood slots");
        out.println();
        out.println("| Slot address | Reference from | Type | Owner |");
        out.println("|---:|---:|---|---|");
        for (long delta = -0x50; delta <= 0x80; delta += 8) {
            Address slot;
            try {
                slot = referenceAddress.add(delta);
            } catch (Exception ex) {
                continue;
            }
            ReferenceIterator refs = currentProgram.getReferenceManager().getReferencesTo(slot);
            int emitted = 0;
            while (refs.hasNext() && emitted < 12) {
                Reference ref = refs.next();
                Function owner = currentProgram.getFunctionManager()
                    .getFunctionContaining(ref.getFromAddress());
                out.printf("| `%s` | `%s` | %s | %s |%n",
                    slot, ref.getFromAddress(),
                    escape(ref.getReferenceType().toString()),
                    owner == null ? "unknown" : "`" + escape(owner.getName()) + "`");
                emitted++;
            }
        }
        out.println();
    }


    private LinkedHashMap<Address, String> findVftablesContaining(Address target)
            throws ghidra.util.exception.CancelledException {
        LinkedHashMap<Address, String> result = new LinkedHashMap<>();
        ghidra.program.model.symbol.SymbolIterator symbols =
            currentProgram.getSymbolTable().getAllSymbols(true);
        while (symbols.hasNext()) {
            monitor.checkCancelled();
            Symbol symbol = symbols.next();
            String name = symbol.getName();
            if (name == null ||
                    !(name.startsWith("vftable") || name.startsWith("??_7")) ||
                    name.contains("meta_ptr")) continue;
            Address table = symbol.getAddress();
            if (tableContainsFunction(table, target)) {
                result.put(table, name);
            }
        }

        // Ghidra sometimes leaves static vtable starts unnamed even when
        // their MSVC COL and function-pointer contents are present.
        for (String candidateHex : new String[] {
                "180363818", "180363820", "1803638e8"
        }) {
            monitor.checkCancelled();
            try {
                Address candidate = toAddr(candidateHex);
                long colPointer = currentProgram.getMemory().getLong(candidate.subtract(8));
                Address col = toAddr(colPointer);
                if (currentProgram.getMemory().getInt(col) != 1) continue;
                if (tableContainsFunction(candidate, target)) {
                    result.put(candidate, "unnamed RTTI vftable (" + readRttiName(candidate) + ")");
                }
            } catch (Exception ignored) {
                // A candidate without a valid readable COL is not a vtable.
            }
        }
        return result;
    }

    private boolean tableContainsFunction(Address table, Address target) {
        try {
            for (long offset = 0; offset <= 0x200; offset += 8) {
                if (currentProgram.getMemory().getLong(table.add(offset)) == target.getOffset()) {
                    return true;
                }
            }
        } catch (Exception ignored) {
        }
        return false;
    }

    private String findMethodOffset(Address table, Address target) {
        try {
            for (long offset = 0; offset <= 0x200; offset += 8) {
                if (currentProgram.getMemory().getLong(table.add(offset)) == target.getOffset()) {
                    return "+0x" + Long.toHexString(offset);
                }
            }
        } catch (Exception ignored) {
        }
        return "unknown";
    }

    private String readRttiName(Address table) {
        try {
            long colPointer = currentProgram.getMemory().getLong(table.subtract(8));
            Address col = toAddr(colPointer);
            int signature = currentProgram.getMemory().getInt(col);
            if (signature != 1) return "COL signature 0x" + Integer.toHexString(signature);
            int typeDescriptorRva = currentProgram.getMemory().getInt(col.add(12));
            Address typeDescriptor = currentProgram.getImageBase()
                .add(Integer.toUnsignedLong(typeDescriptorRva));
            return readCString(typeDescriptor.add(0x10), 512);
        } catch (Exception ex) {
            return "RTTI unavailable: " + ex.getClass().getSimpleName();
        }
    }

    private Function functionAt(String hex) {
        Address address = toAddr(hex);
        Function f = currentProgram.getFunctionManager().getFunctionAt(address);
        if (f == null) f = currentProgram.getFunctionManager().getFunctionContaining(address);
        return f;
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

    private String readCString(Address start, int limit) throws Exception {
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < limit; i++) {
            byte value = currentProgram.getMemory().getByte(start.add(i));
            if (value == 0) break;
            b.append((char)(value & 0xff));
        }
        return b.toString();
    }

    private String escape(String s) {
        return s == null ? "" : s.replace("|", "\\|").replace("`", "\\`");
    }
}
