// Focused static trace of the three-float result from FUN_1801454A0.
// No VSM or S5API code is executed.
import ghidra.app.decompiler.DecompInterface;
import ghidra.app.decompiler.DecompileOptions;
import ghidra.app.decompiler.DecompileResults;
import ghidra.app.script.GhidraScript;
import ghidra.program.model.address.Address;
import ghidra.program.model.listing.Function;
import ghidra.program.model.listing.FunctionIterator;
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
import java.util.List;
import java.util.Map;

public class ExportVsmEventPitchTriple extends GhidraScript {
    private static final String[] SEEDS = {
        "18009cd20", // constructs per-event frame override vectors and calls the triple builder
        "1801454a0", // creates the 3-float event result
        "1801477f0", // second caller: trace alternate pitch-triple input ownership
        "180147f00", // neighboring Note-position consumer for comparison
        "18012cab0", // owner that supplies both Note-position consumer paths
        "18007b7c0", // per-frame vector builder used by FUN_180147F00
        "180148610", // note-relative frame curve builder used by FUN_180147F00
        "18005e9c0", // tick-to-elapsed-time helper used by Note pitch frame expansion
        "18005ebc0", // elapsed-time-to-tick inverse helper
        "180134ff0", // per-note child/parameter iterator
        "180139b70", // last phoneme-position endpoint helper
        "180020c60", // public Note API: clear DirectPitches outside a range
        "180020e10", // public Note API: DirectPitches count
        "180020e60", // public Note API: DirectPitches data view
        "180020b30", // public Note API: set one DirectPitch point
        "180020ba0", // public Note API: set DirectPitches from rendered pitches
        "180020bf0", // public Note API: clear DirectPitches
        "180020da0", // public Note API: shift DirectPitches
        "180137010", // DirectPitches vector range erase/update helper
        "180136840", // DirectPitches vector lower/upper-bound helper
        "1801371e0", // Note +0xF8 vector mutation candidate
        "180136d10", // Note vector/range consumer near DirectPitches
        "180136710", // Note +0xF8/+0x100 element count helper
        "180136730", // Note DirectPitches data-range helper
        "1801347d0", // constructor/move candidate for Note vector members
        "180134bb0", // constructor/move candidate for Note vector members
        "1801451b0", // transforms the parameter vector used by the builder
        "180146fe0", // classifies adjacent boundaries
        "180149330", // finalizes the three-float output sequence
        "180099010", // scalar interpolation helper
        "1801444a0", // exports ordered values from the internal boundary tree
        "180069c30", // typed frame-vector value initialization
        "1800221f0", // typed float-vector allocation
        "180022180", // typed float-vector destruction
        "180036930", // append/copy one float into a typed vector
        "180037f20", // vector storage commit/relocation
        "180148a60", // float-vector append used by curve construction
        "180148b40", // initializes a triple descriptor
        "180148da0", // grows an owned float buffer
        "180148e60"  // appends a descriptor with a float-array member
    };

    @Override
    public void run() throws Exception {
        String[] args = getScriptArgs();
        if (args.length < 1) {
            throw new IllegalArgumentException(
                "Usage: ExportVsmEventPitchTriple.java <output.md>");
        }
        File output = new File(args[0]);
        if (output.getParentFile() != null) output.getParentFile().mkdirs();

        LinkedHashMap<Address, Function> functions = new LinkedHashMap<>();
        for (String seed : SEEDS) {
            monitor.checkCancelled();
            Function function = functionAt(seed);
            if (function != null) functions.put(function.getEntryPoint(), function);
        }
        Function producer = functionAt("18009cd20");

        try (PrintWriter out = new PrintWriter(Files.newBufferedWriter(
                output.toPath(), StandardCharsets.UTF_8))) {
            out.println("# VSM event pitch triple helper trace");
            out.println();
            out.println("> Static Ghidra analysis of the supplied Windows AMD64 VSM.dll only. No target code is executed.");
            out.println();
            out.println("- Program: `" + currentProgram.getName() + "`");
            out.println("- Image base: `" + currentProgram.getImageBase() + "`");
            out.println("- Resolved helper functions: " + functions.size() + " / " + SEEDS.length);
            out.println();

            DecompInterface decompiler = new DecompInterface();
            decompiler.setOptions(new DecompileOptions());
            decompiler.openProgram(currentProgram);
            try {
                for (Map.Entry<Address, Function> entry : functions.entrySet()) {
                    monitor.checkCancelled();
                    Function function = entry.getValue();
                    out.println("## " + function.getName() + " at `" +
                        function.getEntryPoint() + "`");
                    out.println();
                    out.println("- Prototype: `" + function.getReturnType().getDisplayName() +
                        " " + function.getName() + "(" + parameters(function) + ")`");
                    out.println("- Body bytes: " + function.getBody().getNumAddresses());
                    DecompileResults result = decompiler.decompileFunction(
                        function, 90, monitor);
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
                    out.println("### Direct callees");
                    out.println();
                    out.println("| Call site | Target | Function |");
                    out.println("|---:|---:|---|");
                    int callCount = 0;
                    for (Instruction instruction : instructions(function)) {
                        for (Reference reference : instruction.getReferencesFrom()) {
                            if (!reference.getReferenceType().isCall()) continue;
                            Function callee = currentProgram.getFunctionManager()
                                .getFunctionAt(reference.getToAddress());
                            if (callee == null) {
                                callee = currentProgram.getFunctionManager()
                                    .getFunctionContaining(reference.getToAddress());
                            }
                            out.printf("| `%s` | `%s` | %s |%n",
                                instruction.getAddress(), reference.getToAddress(),
                                callee == null ? "unresolved/indirect" : callee.getName());
                            callCount++;
                        }
                    }
                    if (callCount == 0) out.println("| - | - | none recovered |");
                    out.println();
                }
            } finally {
                decompiler.dispose();
            }

            out.println("## FUN_18009CD20 call-site setup for FUN_1801454A0");
            out.println();
            out.println("The window is expanded before the call so Windows x64 stack arguments at caller RSP +0x20 through +0x40 can be reviewed together with register arguments.");
            out.println();
            if (producer == null) {
                out.println("FUN_18009CD20 could not be resolved.");
            } else {
                List<Instruction> all = instructions(producer);
                boolean found = false;
                for (int i = 0; i < all.size(); i++) {
                    Instruction instruction = all.get(i);
                    for (Reference reference : instruction.getReferencesFrom()) {
                        if (!reference.getReferenceType().isCall() ||
                                !reference.getToAddress().equals(toAddr("1801454a0"))) continue;
                        found = true;
                        out.println("### Call at `" + instruction.getAddress() + "`");
                        out.println();
                        printWindow(out, all, i, 42, 10);
                    }
                }
                if (!found) out.println("No direct call reference was recovered.");
            }

            out.println("## Alternate caller setup for FUN_1801454A0");
            out.println();
            Function alternateCaller = functionAt("1801477f0");
            if (alternateCaller == null) {
                out.println("FUN_1801477F0 could not be resolved.");
            } else {
                List<Instruction> alternateInstructions = instructions(alternateCaller);
                boolean foundAlternateCall = false;
                for (int i = 0; i < alternateInstructions.size(); i++) {
                    Instruction instruction = alternateInstructions.get(i);
                    for (Reference reference : instruction.getReferencesFrom()) {
                        if (!reference.getReferenceType().isCall() ||
                                !reference.getToAddress().equals(toAddr("1801454a0"))) continue;
                        foundAlternateCall = true;
                        out.println("### Call at `" + instruction.getAddress() + "`");
                        out.println();
                        printWindow(out, alternateInstructions, i, 48, 12);
                    }
                }
                if (!foundAlternateCall) out.println("No direct call reference was recovered.");
            }
            out.println();

            out.println("## Neighboring Note-position consumer FUN_180147F00");
            out.println();
            Function notePositionConsumer = functionAt("180147f00");
            if (notePositionConsumer == null) {
                out.println("FUN_180147F00 could not be resolved.");
            } else {
                List<Instruction> noteInstructions = instructions(notePositionConsumer);
                for (String targetHex : new String[] {"180135590", "1801356b0", "1801454a0"}) {
                    boolean foundTarget = false;
                    for (int i = 0; i < noteInstructions.size(); i++) {
                        Instruction instruction = noteInstructions.get(i);
                        for (Reference reference : instruction.getReferencesFrom()) {
                            if (!reference.getReferenceType().isCall() ||
                                    !reference.getToAddress().equals(toAddr(targetHex))) continue;
                            foundTarget = true;
                            out.println("### Call to `" + targetHex + "` at `" +
                                instruction.getAddress() + "`");
                            out.println();
                            printWindow(out, noteInstructions, i, 36, 10);
                        }
                    }
                    if (!foundTarget) {
                        out.println("- No direct call to `" + targetHex + "` was recovered.");
                        out.println();
                    }
                }
            }
            out.println();

            out.println("## Shared owner FUN_18012CAB0 call-site setup");
            out.println();
            Function sharedOwner = functionAt("18012cab0");
            if (sharedOwner == null) {
                out.println("FUN_18012CAB0 could not be resolved.");
            } else {
                List<Instruction> ownerInstructions = instructions(sharedOwner);
                for (String targetHex : new String[] {"1801477f0", "180147f00"}) {
                    boolean foundTarget = false;
                    for (int i = 0; i < ownerInstructions.size(); i++) {
                        Instruction instruction = ownerInstructions.get(i);
                        for (Reference reference : instruction.getReferencesFrom()) {
                            if (!reference.getReferenceType().isCall() ||
                                    !reference.getToAddress().equals(toAddr(targetHex))) continue;
                            foundTarget = true;
                            out.println("### Call to `" + targetHex + "` at `" +
                                instruction.getAddress() + "`");
                            out.println();
                            printWindow(out, ownerInstructions, i, 52, 18);
                        }
                    }
                    if (!foundTarget) {
                        out.println("- No direct call to `" + targetHex + "` was recovered.");
                        out.println();
                    }
                }
            }
            out.println();

            out.println("## Per-frame source producers used by FUN_180147F00");
            out.println();
            Function pitchConsumer = functionAt("180147f00");
            if (pitchConsumer == null) {
                out.println("FUN_180147F00 could not be resolved.");
            } else {
                List<Instruction> pitchInstructions = instructions(pitchConsumer);
                for (String targetHex : new String[] {"18007b7c0", "180148610", "180134ff0"}) {
                    boolean foundTarget = false;
                    for (int i = 0; i < pitchInstructions.size(); i++) {
                        Instruction instruction = pitchInstructions.get(i);
                        for (Reference reference : instruction.getReferencesFrom()) {
                            if (!reference.getReferenceType().isCall() ||
                                    !reference.getToAddress().equals(toAddr(targetHex))) continue;
                            foundTarget = true;
                            out.println("### Call to `" + targetHex + "` at `" +
                                instruction.getAddress() + "`");
                            out.println();
                            printWindow(out, pitchInstructions, i, 40, 14);
                        }
                    }
                    if (!foundTarget) {
                        out.println("- No direct call to `" + targetHex + "` was recovered.");
                        out.println();
                    }
                }
            }
            out.println();

            out.println("## Note +0xF8/+0x100 packed-curve field access inventory");
            out.println();
            out.println("The function FUN_180148610 reads a vector header at Note +0xF8/+0x100. This inventory records every instruction whose memory operand uses either displacement. A hit is not automatically a Note access; the containing function and neighboring dataflow still need review.");
            out.println();
            Map<Address, Function> curveFieldOwners = new LinkedHashMap<>();
            Map<Address, List<String>> curveFieldInstructions = new LinkedHashMap<>();
            Map<Address, Integer> curveFieldMask = new LinkedHashMap<>();
            InstructionIterator curveScan = currentProgram.getListing()
                .getInstructions(currentProgram.getMinAddress(), true);
            while (curveScan.hasNext()) {
                monitor.checkCancelled();
                Instruction instruction = curveScan.next();
                Function owner = currentProgram.getFunctionManager()
                    .getFunctionContaining(instruction.getAddress());
                if (owner == null) continue;
                int mask = 0;
                for (int operandIndex = 0;
                     operandIndex < instruction.getNumOperands(); operandIndex++) {
                    String representation =
                        instruction.getDefaultOperandRepresentation(operandIndex);
                    if (representation == null ||
                        !representation.contains("[") ||
                        !representation.contains("]")) continue;
                    for (Object operandObject : instruction.getOpObjects(operandIndex)) {
                        if (!(operandObject instanceof ghidra.program.model.scalar.Scalar)) continue;
                        long displacement =
                            ((ghidra.program.model.scalar.Scalar) operandObject).getUnsignedValue();
                        if (displacement == 0xF8L) mask |= 1;
                        if (displacement == 0x100L) mask |= 2;
                    }
                }
                if (mask == 0) continue;
                Address entry = owner.getEntryPoint();
                curveFieldOwners.put(entry, owner);
                curveFieldMask.put(entry, curveFieldMask.getOrDefault(entry, 0) | mask);
                List<String> lines = curveFieldInstructions.get(entry);
                if (lines == null) {
                    lines = new ArrayList<>();
                    curveFieldInstructions.put(entry, lines);
                }
                if (lines.size() < 24) {
                    lines.add(instruction.getAddress() + "  " + instruction.toString());
                }
            }
            out.println("- Functions with a +0xF8 access: " +
                curveFieldMask.values().stream().filter(mask -> (mask & 1) != 0).count());
            out.println("- Functions with a +0x100 access: " +
                curveFieldMask.values().stream().filter(mask -> (mask & 2) != 0).count());
            out.println();
            for (Map.Entry<Address, List<String>> entry : curveFieldInstructions.entrySet()) {
                Function owner = curveFieldOwners.get(entry.getKey());
                int mask = curveFieldMask.get(entry.getKey());
                out.println("### " + owner.getName() + " at `" + owner.getEntryPoint() +
                    "` (fields: " + ((mask & 1) != 0 ? "+0xF8 " : "") +
                    ((mask & 2) != 0 ? "+0x100" : "") + ")");
                out.println();
                for (String line : entry.getValue()) {
                    out.println("- `" + line + "`");
                }
                out.println();
            }

            out.println("## Named VSM Note pitch/direct-pitch API inventory");
            out.println();
            out.println("| Function | Entry |");
            out.println("|---|---:|");
            FunctionIterator allFunctions = currentProgram.getFunctionManager().getFunctions(true);
            int namedPitchFunctions = 0;
            while (allFunctions.hasNext()) {
                monitor.checkCancelled();
                Function candidate = allFunctions.next();
                String lowerName = candidate.getName().toLowerCase(java.util.Locale.ROOT);
                if (candidate.getName().startsWith("VIS_VSM_WIVSMNote_") &&
                        (lowerName.contains("pitch") || lowerName.contains("direct"))) {
                    out.printf("| `%s` | `%s` |%n",
                        candidate.getName(), candidate.getEntryPoint());
                    namedPitchFunctions++;
                }
            }
            if (namedPitchFunctions == 0) {
                out.println("| - | no Note pitch-named functions recovered |");
            }
            out.println();

            out.println("## Note DirectPitches mutation candidate call sites");
            out.println();
            for (String targetHex : new String[] {"1801371e0", "180136d10", "180020c60"}) {
                Function target = functionAt(targetHex);
                if (target == null) continue;
                ReferenceIterator references = currentProgram.getReferenceManager()
                    .getReferencesTo(target.getEntryPoint());
                while (references.hasNext()) {
                    monitor.checkCancelled();
                    Reference reference = references.next();
                    if (!reference.getReferenceType().isCall()) continue;
                    Function caller = currentProgram.getFunctionManager()
                        .getFunctionContaining(reference.getFromAddress());
                    if (caller == null) continue;
                    List<Instruction> callerInstructions = instructions(caller);
                    int callIndex = -1;
                    for (int i = 0; i < callerInstructions.size(); i++) {
                        if (callerInstructions.get(i).getAddress().equals(reference.getFromAddress())) {
                            callIndex = i;
                            break;
                        }
                    }
                    out.println("### `" + targetHex + "` called by " +
                        caller.getName() + " at `" + reference.getFromAddress() + "`");
                    out.println();
                    printWindow(out, callerInstructions, callIndex, 36, 12);
                }
            }
            out.println();

            out.println("## DirectPitches frame-expansion fill constant at 0x180358BB4");
            out.println();
            Address frameCurveFillAddress = toAddr("180358bb4");
            byte[] frameCurveFillBytes = new byte[16];
            try {
                currentProgram.getMemory().getBytes(frameCurveFillAddress, frameCurveFillBytes);
                java.nio.ByteBuffer fillBuffer = java.nio.ByteBuffer
                    .wrap(frameCurveFillBytes)
                    .order(java.nio.ByteOrder.LITTLE_ENDIAN);
                StringBuilder hexBytes = new StringBuilder();
                for (int i = 0; i < frameCurveFillBytes.length; i++) {
                    if (i > 0) hexBytes.append(' ');
                    hexBytes.append(String.format("%02X", frameCurveFillBytes[i] & 0xff));
                }
                out.println("- Address: `" + frameCurveFillAddress + "`");
                out.println("- First 16 bytes (little endian): `" + hexBytes + "`");
                out.println("- DWORD[0]: `0x" +
                    Integer.toHexString(fillBuffer.getInt(0)) + "`");
                out.println("- FLOAT[0]: " + Float.intBitsToFloat(fillBuffer.getInt(0)));
                out.println("- DWORD[1]: `0x" +
                    Integer.toHexString(fillBuffer.getInt(4)) + "`");
                out.println("- FLOAT[1]: " + Float.intBitsToFloat(fillBuffer.getInt(4)));
            } catch (Exception exception) {
                out.println("- Memory read failed: " + exception.getMessage());
            }
            out.println();
            out.println("| Reference from | Function | Type |");
            out.println("|---:|---|---|");
            ReferenceIterator curveFillRefs =
                currentProgram.getReferenceManager().getReferencesTo(frameCurveFillAddress);
            int curveFillRefCount = 0;
            while (curveFillRefs.hasNext()) {
                monitor.checkCancelled();
                Reference reference = curveFillRefs.next();
                Function owner = currentProgram.getFunctionManager()
                    .getFunctionContaining(reference.getFromAddress());
                out.printf("| `%s` | %s | %s |%n",
                    reference.getFromAddress(),
                    owner == null ? "unknown" :
                        owner.getName() + " (`" + owner.getEntryPoint() + "`)",
                    reference.getReferenceType());
                curveFillRefCount++;
            }
            if (curveFillRefCount == 0) out.println("| - | no references recovered | - |");
            out.println();
            out.println("The timebase helpers FUN_18005E9C0 and FUN_18005EBC0 are also decompiled above. Compare their caller arithmetic with the Note-local DirectPitches frame builder before assigning a frame-index equation.");

            out.println("## Event override fill-value data at 0x180351FC8");
            out.println();
            Address fillAddress = toAddr("180351fc8");
            out.println("- Address: `" + fillAddress + "`");
            ghidra.program.model.listing.Data data =
                currentProgram.getListing().getDataAt(fillAddress);
            out.println("- Listing data: " +
                (data == null ? "undefined/untyped" :
                    data.getDataType().getDisplayName() + " / " + data));
            byte[] raw = new byte[16];
            try {
                currentProgram.getMemory().getBytes(fillAddress, raw);
                StringBuilder bytes = new StringBuilder();
                for (int i = 0; i < raw.length; i++) {
                    if (i > 0) bytes.append(' ');
                    bytes.append(String.format("%02X", raw[i] & 0xff));
                }
                java.nio.ByteBuffer littleEndian =
                    java.nio.ByteBuffer.wrap(raw).order(java.nio.ByteOrder.LITTLE_ENDIAN);
                out.println("- First 16 bytes (little endian): `" + bytes + "`");
                out.println("- DWORD[0] decimal: " + littleEndian.getInt(0));
                out.println("- DWORD[0] hex: `0x" +
                    Integer.toHexString(littleEndian.getInt(0)) + "`");
                out.println("- FLOAT[0]: " +
                    Float.intBitsToFloat(littleEndian.getInt(0)));
            } catch (Exception exception) {
                out.println("- Memory read failed: " + exception.getMessage());
            }
            out.println("- Direct references to this address:");
            out.println();
            out.println("| From | Function | Reference type |");
            out.println("|---:|---|---|");
            ReferenceIterator fillRefs = currentProgram.getReferenceManager()
                .getReferencesTo(fillAddress);
            int fillRefCount = 0;
            while (fillRefs.hasNext()) {
                monitor.checkCancelled();
                Reference reference = fillRefs.next();
                Function owner = currentProgram.getFunctionManager()
                    .getFunctionContaining(reference.getFromAddress());
                out.printf("| `%s` | %s | %s |%n",
                    reference.getFromAddress(),
                    owner == null ? "unknown" :
                        owner.getName() + " (" + owner.getEntryPoint() + ")",
                    reference.getReferenceType());
                fillRefCount++;
            }
            if (fillRefCount == 0) out.println("| - | none recovered | - |");
            out.println();

            out.println("## Direct callers of selected helpers");
            out.println();
            out.println("| Target | Caller | Call site |");
            out.println("|---|---|---:|");
            for (Map.Entry<Address, Function> entry : functions.entrySet()) {
                Function target = entry.getValue();
                ReferenceIterator references = currentProgram.getReferenceManager()
                    .getReferencesTo(target.getEntryPoint());
                while (references.hasNext()) {
                    monitor.checkCancelled();
                    Reference reference = references.next();
                    if (!reference.getReferenceType().isCall()) continue;
                    Function caller = currentProgram.getFunctionManager()
                        .getFunctionContaining(reference.getFromAddress());
                    out.printf("| %s | %s | `%s` |%n",
                        target.getName(),
                        caller == null ? "unknown" :
                            caller.getName() + " (" + caller.getEntryPoint() + ")",
                        reference.getFromAddress());
                }
            }
            out.println();
            out.println("## Interpretation limits");
            out.println();
            out.println("- The three 32-bit output lanes remain unnamed unless their direct dataflow establishes a narrow description.");
            out.println("- Event selector, modulation, section, and frame-override values are not automatically UI parameters.");
            out.println("- This report is static decompilation only; no vendor code was executed.");
        }
        println("Event pitch triple report written: " + output.getAbsolutePath());
    }

    private Function functionAt(String hex) {
        Address address = toAddr(hex);
        Function function = currentProgram.getFunctionManager().getFunctionAt(address);
        if (function == null) {
            function = currentProgram.getFunctionManager().getFunctionContaining(address);
        }
        return function;
    }

    private List<Instruction> instructions(Function function) {
        List<Instruction> result = new ArrayList<>();
        InstructionIterator iterator = currentProgram.getListing()
            .getInstructions(function.getBody(), true);
        while (iterator.hasNext()) result.add(iterator.next());
        return result;
    }

    private void printWindow(PrintWriter out, List<Instruction> instructions,
                             int center, int before, int after) {
        int begin = Math.max(0, center - before);
        int end = Math.min(instructions.size(), center + after + 1);
        out.println("```asm");
        for (int i = begin; i < end; i++) {
            Instruction instruction = instructions.get(i);
            out.println(instruction.getAddress() + "  " + instruction);
        }
        out.println("```");
        out.println();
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
