// Static discovery of VSM vtables that can implement the selector-2/4
// provider interface consumed by FUN_18007B7C0. No target code is executed.
import ghidra.app.script.GhidraScript;
import ghidra.program.model.address.Address;
import ghidra.program.model.listing.Function;
import ghidra.program.model.symbol.Reference;
import ghidra.program.model.symbol.ReferenceIterator;
import ghidra.program.model.symbol.Symbol;
import ghidra.program.model.symbol.SymbolIterator;
import ghidra.program.model.mem.MemoryAccessException;
import java.io.File;
import java.io.PrintWriter;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;

public class ExportVsmProviderInterface extends GhidraScript {
    private static final long[] REQUIRED_SLOTS = {0x158, 0x168, 0x188};
    private static final long[] CONTEXT_SLOTS = {
        0x150, 0x158, 0x160, 0x168, 0x170, 0x178, 0x180, 0x188, 0x190, 0x198
    };

    @Override
    public void run() throws Exception {
        String[] args = getScriptArgs();
        if (args.length < 1) {
            throw new IllegalArgumentException(
                "Usage: ExportVsmProviderInterface.java <output.md>");
        }
        File output = new File(args[0]);
        if (output.getParentFile() != null) output.getParentFile().mkdirs();

        try (PrintWriter out = new PrintWriter(Files.newBufferedWriter(
                output.toPath(), StandardCharsets.UTF_8))) {
            out.println("# VSM selector provider vtable discovery");
            out.println();
            out.println("> Static Ghidra analysis of the supplied Windows AMD64 VSM.dll. No VSM or S5API code is executed.");
            out.println();
            out.println("- Program: `" + currentProgram.getName() + "`");
            out.println("- Image base: `" + currentProgram.getImageBase() + "`");
            out.println();
            out.println("## Target virtual-call contract");
            out.println();
            out.println("FUN_18007B7C0 receives its provider as argument 2 and dispatches:");
            out.println();
            out.println("| Byte offset | Selector | Recovered role |");
            out.println("|---:|---:|---|");
            out.println("| `+0x158` | 2 or 4 | Number of indexed entries |");
            out.println("| `+0x168` | 2 or 4 plus index | Indexed entry object |");
            out.println("| `+0x188` | 2 or 4 | Integer default value |");
            out.println();
            out.println("The caller FUN_180147F00 obtains this provider pointer from the qword at its argument-3 +0x90. These offsets are callsite facts, not a semantic property name.");
            out.println();
            out.println("## Vtable candidates");
            out.println();
            out.println("Candidates below are named vftable symbols for which all three required slots resolve to functions inside the loaded module. Adjacent slots are included for review. A matching layout alone does not prove the instance passed by FUN_180147F00 uses the table.");
            out.println();
            out.println("| Vftable symbol | Address | +0x158 | +0x168 | +0x188 |");
            out.println("|---|---:|---|---|---|");

            SymbolIterator symbols = currentProgram.getSymbolTable().getAllSymbols(true);
            int candidateCount = 0;
            while (symbols.hasNext()) {
                monitor.checkCancelled();
                Symbol symbol = symbols.next();
                String name = symbol.getName();
                if (name == null ||
                    !(name.startsWith("??_7") ||
                      name.toLowerCase().contains("vftable") ||
                      name.toLowerCase().contains("vtable"))) {
                    continue;
                }

                Address table = symbol.getAddress();
                Address[] targets = new Address[REQUIRED_SLOTS.length];
                Function[] functions = new Function[REQUIRED_SLOTS.length];
                boolean complete = true;
                for (int i = 0; i < REQUIRED_SLOTS.length; i++) {
                    try {
                        long pointer = currentProgram.getMemory().getLong(
                            table.add(REQUIRED_SLOTS[i]));
                        if (pointer == 0L) {
                            complete = false;
                            break;
                        }
                        Address target = toAddr(pointer);
                        Function function = currentProgram.getFunctionManager()
                            .getFunctionAt(target);
                        if (function == null) {
                            function = currentProgram.getFunctionManager()
                                .getFunctionContaining(target);
                        }
                        if (function == null) {
                            complete = false;
                            break;
                        }
                        targets[i] = target;
                        functions[i] = function;
                    } catch (MemoryAccessException | ghidra.program.model.address.AddressOverflowException ex) {
                        complete = false;
                        break;
                    }
                }
                if (!complete) continue;

                candidateCount++;
                out.printf("| `%s` | `%s` | `%s` | `%s` | `%s` |%n",
                    escapeCell(name), table, functionLabel(functions[0], targets[0]),
                    functionLabel(functions[1], targets[1]),
                    functionLabel(functions[2], targets[2]));

                out.println();
                out.println("### `" + escapeHeading(name) + "` at `" + table + "`");
                out.println();
                out.println("| Slot offset | Target | Resolved function |");
                out.println("|---:|---:|---|");
                for (long offset : CONTEXT_SLOTS) {
                    try {
                        long pointer = currentProgram.getMemory().getLong(table.add(offset));
                        if (pointer == 0L) continue;
                        Address target = toAddr(pointer);
                        Function function = currentProgram.getFunctionManager()
                            .getFunctionAt(target);
                        if (function == null) {
                            function = currentProgram.getFunctionManager()
                                .getFunctionContaining(target);
                        }
                        out.printf("| `+0x%x` | `%s` | %s |%n", offset, target,
                            function == null ? "unresolved" : "`" + escapeCell(function.getName()) + "`");
                    } catch (MemoryAccessException | ghidra.program.model.address.AddressOverflowException ex) {
                        out.printf("| `+0x%x` | - | unreadable |%n", offset);
                    }
                }
                out.println();

                out.println("#### References to vftable address");
                out.println();
                out.println("| Reference from | Function |");
                out.println("|---:|---|");
                ReferenceIterator references = currentProgram.getReferenceManager()
                    .getReferencesTo(table);
                int referenceCount = 0;
                while (references.hasNext() && referenceCount < 30) {
                    monitor.checkCancelled();
                    Reference reference = references.next();
                    Function owner = currentProgram.getFunctionManager()
                        .getFunctionContaining(reference.getFromAddress());
                    out.printf("| `%s` | %s |%n", reference.getFromAddress(),
                        owner == null ? "unknown" : "`" + escapeCell(owner.getName()) + "`");
                    referenceCount++;
                }
                if (referenceCount == 0) {
                    out.println("| - | no direct references recovered |");
                }
                out.println();
            }

            out.println("Candidate vftable count: " + candidateCount);
            out.println();
            out.println("## Relevant caller handoff");
            out.println();
            out.println("`FUN_18012CAB0` passes the value at `param_1 + 0x90` as argument 3 to `FUN_180147F00`. The latter passes that value as argument 2 to `FUN_18007B7C0`. This establishes the object handoff but does not prove which candidate table is instantiated on every track.");
            out.println();
            out.println("## Scope cautions");
            out.println();
            out.println("- This report enumerates static vftable symbols and their stored function pointers.");
            out.println("- A matching slot layout is a candidate, not proof of the runtime object's dynamic type.");
            out.println("- No editor property label, UI controller name, or mapping to VEA PitchPoint is inferred.");
            out.println("- Static analysis only; no vendor code is executed.");
        }
        println("VSM provider interface report written: " + output.getAbsolutePath());
    }

    private String functionLabel(Function function, Address target) {
        return escapeCell(function.getName()) + " (`" + target + "`)";
    }

    private String escapeCell(String value) {
        return value.replace("|", "\\|");
    }

    private String escapeHeading(String value) {
        return value.replace("`", "\\`");
    }
}
