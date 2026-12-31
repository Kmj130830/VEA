// Deep static trace of the S5API render hot path and model-context calls.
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
import java.util.Map;

public class ExportS5RendererPath extends GhidraScript {
    private static final int MAX_FUNCTIONS = 320;
    private static final int MAX_DEPTH = 3;
    private static final class Work {
        final Function function;
        final int depth;
        Work(Function f, int d) { function = f; depth = d; }
    }

    @Override
    public void run() throws Exception {
        String[] args = getScriptArgs();
        if (args.length < 1) throw new IllegalArgumentException("Usage: ExportS5RendererPath.java <output.md>");
        File output = new File(args[0]);
        if (output.getParentFile() != null) output.getParentFile().mkdirs();

        LinkedHashMap<Address, Function> selected = new LinkedHashMap<>();
        ArrayDeque<Work> queue = new ArrayDeque<>();

        // Prioritize the phone-feature render-context owner and its category
        // tree builder before the broader generic frame call closure can fill
        // the bounded selection set.
        String[] priorityPhoneContextSeeds = {
            "1800591d0", "180050aa0",
            // The +0x4B8 panel's float/half projection weights are loaded by
            // FUN_1800ced10. Keep its tensor converter and exact typed-value
            // extraction helpers in the bounded report before the broad closure.
            "1800ced10", "180131320", "1800be330", "1800c0960",
            "1800b6a20", "1800db910", "1800dbad0", "1800e7320",
            "1800dc260", "18007b870",
            // Provider-side lane-A production path from Func_133d38ab.
            "180084040", "18003ab70", "18006f300",
            "180007a90", "180007ec0", "180074f70", "18003f4b0",
            // Per-row destination-lane filter and native row growth helpers.
            "1800789f0", "18000d410"
        };
        for (String seedHex : priorityPhoneContextSeeds) {
            Function seed = currentProgram.getFunctionManager().getFunctionAt(toAddr(seedHex));
            if (seed == null) {
                seed = currentProgram.getFunctionManager().getFunctionContaining(toAddr(seedHex));
            }
            if (seed != null && !selected.containsKey(seed.getEntryPoint())) {
                selected.put(seed.getEntryPoint(), seed);
                queue.addLast(new Work(seed, 0));
            }
        }

        try (PrintWriter out = new PrintWriter(Files.newBufferedWriter(output.toPath(), StandardCharsets.UTF_8))) {
            out.println("# S5API render hot-path deep trace");
            out.println();
            out.println("> Static analysis only. No target code is executed.");
            out.println();
            out.println("- Program: " + currentProgram.getName());
            out.println("- Architecture: " + currentProgram.getLanguage().getLanguageID().getIdAsString());
            out.println("- Image base: " + currentProgram.getImageBase());
            out.println();

            String[] seedNames = {
                "Func_92864e29", "Func_417eec3e", "Func_6b47c126",
                "Func_47a12a73", "Func_133d38ab", "Func_2db29822"
            };
            for (String name : seedNames) {
                SymbolIterator symbols = currentProgram.getSymbolTable().getAllSymbols(true);
                while (symbols.hasNext()) {
                    monitor.checkCancelled();
                    Symbol s = symbols.next();
                    if (!s.getName().equals(name)) continue;
                    Function f = currentProgram.getFunctionManager().getFunctionAt(s.getAddress());
                    if (f == null) f = currentProgram.getFunctionManager().getFunctionContaining(s.getAddress());
                    if (f != null && !selected.containsKey(f.getEntryPoint())) {
                        selected.put(f.getEntryPoint(), f);
                        queue.addLast(new Work(f, 0));
                    }
                }
            }

            // Explicitly retain the upstream note/event feature path and
            // its frame/history helpers. These are easy to lose when the
            // generic call closure reaches its function cap.
            String[] internalSeeds = {
                // Direct callers of FUN_180076080 and FUN_180077520.
                // These functions own separate frame-processing callsites;
                // decompile them explicitly to trace who constructs/passes
                // the 0x38-byte stage descriptors and their operator tables.
                "18002ced0", "18002b780", "18002ad50", "18002b080", "180030730",
                "1801361f0", "180131fa0", "1801269f0", "1801270a0",
                "1801272b0", "180127120", "180127330", "180126c20",
                "180126e30", "180126d40", "1801271a0",
                // Trace the first render argument's pointer-slot clone and
                // the getter that unwraps its underlying render-context root.
                "1800ccce0", "1800c4730",
                "18006c720", "180074a50", "180076080", "180077520",
                "180028cf0", "180039ae0", "18003ab70", "18003e920",
                // Preserve both known owners of the timed-phone frame builder.
                // Their incoming timing/control arguments differ and must not
                // be collapsed into one assumed VSM call path.
                "180084040", "180085d10",
                // Trace the actual render-context constructor for the
                // +0x6e0 pre-projection object and its matrix-loading helpers.
                "18008e350", "180057880", "18005df50", "180065510",
                "180056d60", "180060270", "180068190", "180064670",
                "18007a0a0", "18003be50", "18006fdb0",
                "18006b8b0", "18006eb60", "18003e540", "180040d50",
                "180074350", "180074400", "180074580", "180074a10",
                "180074a50", "180074580", "180074400", "180074350",
                "180077c40", "18007bf80", "18007ef90", "18007d000",
                "18006bfa0", "18006c2d0", "18006c6f0", "18006e670",
                "180007740", "180007a90", "180007ec0", "180007330",
                "180007cb0", "18006a860", "1800782e0", "180078590",
                "180001010", "1800066f0", "180010990", "180008a60",
                "180014230", "180006920", "1800148b0",
                // Trace construction of the per-render phone-category map.
                "180012b40", "1800591d0", "1800290f0", "18005b9a0",
                "18005c890", "18005cba0", "18004f9d0", "1800522f0",
                "18000adc0", "18000b100", "180026f60", "18007abf0",
                // The render-context phone-category tree is passed into
                // FUN_180074a50 separately from the global alias tree.
                // Force its initializer and adjacent subobject constructors
                // into the report instead of relying on the bounded closure.
                "180050aa0", "180013410", "180012030", "180011be0",
                // Large DSP subobject constructors reached from FUN_180012b40.
                // Their owner-relative address is lVar7 + 0xE8, not the
                // Func_417eec3e phone descriptor at its separate param_1 + 0xD0.
                "180013830", "180013c00",
                // Resolve the 128-bit getter-key formatting and option-tree
                // lookup/decode helpers before assigning names to these hashes.
                "18001acc0", "180081e20", "180083610", "180081940",
                // Alternate typed-float tensor wrappers copy the decoded
                // std::vector<float> into shared storage through this helper.
                "180010ba0",
                "18000fd80", "18000fe80", "18000fe00",
                // Phone descriptor getters read the scalar fields copied
                // into FUN_180056d60's context object by Func_5fd62874.
                "180020920", "18001b7e0", "180026b40", "180025c00",
                "180022580", "180026500", "1800231e0", "18001c370",
                "180021990", "180022f20", "180022000", "18001c210",
                // Optional pre-projection defaults and override properties.
                "18001fab0", "180021000", "180020500",
                // The same constructor prepares duration, context and alias
                // subobjects which feed the descriptor's stack arguments.
                "18004c950", "1800417d0", "180047cb0", "18004e1e0",
                "18004c460", "18004c6a0", "18004d170",
                // Phone descriptor and feature-context constructor helpers.
                "180011680", "180011e80", "18005a980", "180032750",
                // The phone-label -> category-index map builder walks the
                // global grouped phone inventory at DAT_1801c4160/4168.
                "18006c520", "1800103e0", "180197460",
                "18004be40", "18004cb90",
                // CRT/global constructor that populates DAT_1801c4160,
                // and the helper calls that materialize grouped phone strings.
                "180003a90", "180011120", "1800111c0", "180010500",
                "1800111c0", "18007b370",
                // Explicitly trace the output transform descriptor and its
                // construction path; do not infer its fields from matching
                // offsets in unrelated render-state objects.
                "18012c740", "180040630", "18012b150", "18012ad70", "18012ac30",
                "18012b140", "18012b320", "18012b330",
                "18012b4a0", "18012b620", "18012bb30",
                "180129190", "180129450", "180128a50", "1800db6c0",
                // Public/internal render wrappers and the actual render-context
                // forward orchestrator. The sequence-to-spectral position map
                // must be recovered from this path, not guessed from 513 bins.
                "180126c20", "180126e30", "1800aec40", "1800aeea0",
                "1800aed70", "1800aef40", "1800aeb10",
                "1800c1a30", "1800ccdb0", "1800ccafd",
                "180127720", "180127a40",
                "18012b470", "18012b450", "18012c730", "18001a840", "180129a50", "180129540", "1800c7ad0",
                "180128c40", "180129240", "180129760", "1800d8940", "1800bca40", "1800af170",
                // The VTB2 +0x4B8 phone panel is passed to one of two
                // selector-dependent helpers before Dense input staging.
                // Trace these panel producer/transform candidates directly.
                "180131220", "1800c3840", "180185244",
                "1800af230", "180126940", "180127220", "180127630",
                // Trace the VTB2 sequence's prebuilt input-vector owner:
                // FUN_1800c1a30 reads the data pointer at render state +0x380,
                // while FUN_1800becd0 destroys the adjacent +0x368/+0x380/+0x398
                // vector-like members through FUN_1800daae0.
                "1800becd0", "1800daae0",
                // Candidate +0x4B8 vector owners. These are intentionally
                // decompiled separately: equal byte offsets do not establish
                // that each base pointer is the same renderer-root object.
                "180013c00", "1800181e0", "18009acc0",
                "1800bca40", "180131fa0", "1800d5a00",
                // S5API slot 8 is a six-integer descriptor getter, not a
                // +0x4B8 tensor setter; slot 9 computes an event end index.
                "180097ba0", "18009aa60",
                // The output overlap descriptor is built by the render-state
                // configuration helper chain; retain every constructor and
                // transfer helper explicitly in the static report.
                "1800d5a00", "1800b8d20", "1800b8e00",
                "180127d00", "180127dc0", "1800ad9d0", "1800ada20",
                // Explicit frame-window generator and its math helpers.
                "18012a9a0", "180082db0", "18007b870",
                // FFT plan creation used by the output transform descriptor.
                "18004e580", "18004e620", "18002ace0", "180010110",
                "180040630", "180082a30", "18007d700", "18007fca0",
                "18007a000", "18000fc20",
                // Active carrier source arrays and their native tensor-property factories.
                "1800e9ac0", "1800e9900", "1800e9740", "1800e9580",
                "1800d5970", "1800c0960", "1800adca0",
                // Trace the Alternate reverse-transition tensor materialization.
                // FUN_1800ced10 selects hash -> Alternate property getters ->
                // FUN_1800d5970 -> typed value decode -> shared float-vector attach.
                // These helpers establish whether VTB2 payload order is
                // preserved before FUN_1800c72d0 consumes the [M][3*C] matrix.
                "1801237e0", "180124740",
                "1800b8b20", "1800c0320", "1800b0590",
                "1800d44b0", "1800d47c0", "1800c72d0", "1800c6390",
                "1800e6de0", "1800dc260", "1800b6d40",
                // Multi-part modulation CPU dispatch and ISA capability helpers.
                "1800dc2e0", "18003cbe0",
                // Optional per-part output-head mask controls stored at
                // render-root +0x3405 and +0x3411.
                "1800e3030", "1800e2770",
                // Multi-part output head: force the four-part interpolation,
                // complex modulation, and per-vector affine helpers into the
                // bounded static decompilation report. These helpers are the
                // missing bridge from 32-channel residual features to the
                // two terminal spectrum planes.
                "1800c3930", "1800c4080", "1800c39f0",
                // Resolve the active carrier GEMM's exact input layout and
                // the 32-to-8 projection/normalization contracts separately.
                "1800c3740", "1800c5260", "1800c7920",
                "1800d52b0", "1800d5610", "1800cea30", "1800ceba0",
                // Residual-state record worker: inspect the final two per-record arrays
                // passed from FUN_1800c5d50 rather than infer their purpose from layout.
                "1800c67e0",
                // Residual-state record orchestrator: FUN_1800c67e0 only consumes
                // the +0x50 history descriptor; inspect its caller for +0x70 use.
                "1800c5d50",
                // Trace the +0x2F8 state-record vector lifecycle: vector growth,
                // per-record copy construction/assignment and destruction.
                "1800af720", "1800bbcc0", "1800c05e0", "1800be930",
                // Populate the root scalar fields consumed by FUN_1800d5a00.
                "1800ced10", "1800bc5e0", "1800d4bf0", "1800d5a00",
                "1800ccafd",
                // FUN_1800c3740 forwards the Dense GEMM contract to this
                // native dispatcher. Decompile it explicitly to verify matrix
                // order, strides, and the actual backend call selected.
                "18013aa00", "18013a850"
            };
            out.println("## Explicit internal call targets");
            out.println();
            out.println("| Address | Function | Body bytes |");
            out.println("|---:|---|---:|");
            for (String hex : internalSeeds) {
                monitor.checkCancelled();
                Address address = toAddr(hex);
                Function f = currentProgram.getFunctionManager().getFunctionAt(address);
                if (f == null) f = currentProgram.getFunctionManager().getFunctionContaining(address);
                if (f == null) {
                    out.printf("| %s | not recovered | - |%n", hex);
                    continue;
                }
                if (!selected.containsKey(f.getEntryPoint())) {
                    selected.put(f.getEntryPoint(), f);
                    queue.addLast(new Work(f, 0));
                }
                out.printf("| %s | %s | %d |%n", hex, f.getName(), f.getBody().getNumAddresses());
            }
            out.println();

            out.println("## Direct callers of candidate VTB2 +0x4B8 vector owners");
            out.println();
            out.println("The +0x4B8 whole-program scan found these candidate writes/reads. This section records their direct callers and queues those caller functions for decompilation, so the base object's provenance can be compared with the render-root passed to FUN_1800c7ad0.");
            out.println();
            out.println("| Candidate owner/helper | Direct caller | Caller entry | Call site |");
            out.println("|---|---|---:|---:|");
            String[][] vtb2PanelTargets = {
                {"180013c00", "large phone/DSP context subobject constructor"},
                {"1800181e0", "vector-like member copy/assignment helper"},
                {"18009acc0", "candidate +0x4B8 vector setter"},
                {"1800bca40", "render-state root constructor"},
                {"180131fa0", "candidate render/model state initializer"},
                {"1800d5a00", "render-state destructor/cleanup"}
            };
            int vtb2PanelCallerCount = 0;
            for (String[] target : vtb2PanelTargets) {
                Address targetAddress = toAddr(target[0]);
                Function targetFunction =
                    currentProgram.getFunctionManager().getFunctionAt(targetAddress);
                if (targetFunction == null) {
                    targetFunction = currentProgram.getFunctionManager()
                        .getFunctionContaining(targetAddress);
                }
                if (targetFunction != null && !selected.containsKey(targetFunction.getEntryPoint()) &&
                    selected.size() < MAX_FUNCTIONS) {
                    selected.put(targetFunction.getEntryPoint(), targetFunction);
                    queue.addLast(new Work(targetFunction, 0));
                }
                ReferenceIterator refs =
                    currentProgram.getReferenceManager().getReferencesTo(targetAddress);
                int targetCallerCount = 0;
                while (refs.hasNext()) {
                    monitor.checkCancelled();
                    Reference ref = refs.next();
                    if (!ref.getReferenceType().isCall()) continue;
                    Function caller = currentProgram.getFunctionManager()
                        .getFunctionContaining(ref.getFromAddress());
                    if (caller == null) continue;
                    targetCallerCount++;
                    vtb2PanelCallerCount++;
                    if (!selected.containsKey(caller.getEntryPoint()) &&
                        selected.size() < MAX_FUNCTIONS) {
                        selected.put(caller.getEntryPoint(), caller);
                        queue.addLast(new Work(caller, 0));
                    }
                    out.printf("| %s at %s | %s | %s | %s |%n",
                        target[1], targetAddress, caller.getName(),
                        caller.getEntryPoint(), ref.getFromAddress());
                }
                if (targetCallerCount == 0) {
                    out.printf("| %s at %s | no direct caller recovered | - | - |%n",
                        target[1], targetAddress);
                }
            }
            out.println();
            out.println("- Direct caller edges recovered: " + vtb2PanelCallerCount);
            out.println("- Pointer identity is still unproven until each caller's argument setup is traced against the c7ad0 render-root argument.");
            out.println();

            out.println("## Instruction windows for the VTB2 +0x4B8 phone-panel member");
            out.println();
            out.println("The renderer-root constructor zeroes the three-qword member at +0x4B8, and its copy constructor does not copy that member. FUN_1800d5a00 contains one address-forming instruction at 0x1800d63db. Preserve the exact neighboring instructions to identify which helper receives that member address and whether it is a descriptor read, allocation, copy, or value producer.");
            out.println();
            String[][] vtb2PhonePanelSites = {
                {"1800d63db", "FUN_1800d5a00 root +0x4B8 address formation"},
                {"1800c9f2f", "FUN_1800c7ad0 phone panel pointer read"},
                {"1800ca48e", "FUN_1800c7ad0 alternate phone panel pointer read"},
                {"1800ca4df", "FUN_1800c7ad0 phone panel pointer use"},
                {"1800ca80a", "FUN_1800c7ad0 phone panel memcpy source"},
                {"1800c9f7b", "FUN_1800c7ad0 selector branch calls FUN_180131220"},
                {"1800c9fac", "FUN_1800c7ad0 selector branch calls FUN_1800c3840"},
                {"1800ca4a4", "FUN_1800c7ad0 per-float phone panel transform"}
            };
            for (String[] target : vtb2PhonePanelSites) {
                monitor.checkCancelled();
                Address focusAddress = toAddr(target[0]);
                Instruction focus = currentProgram.getListing().getInstructionAt(focusAddress);
                Function owner = currentProgram.getFunctionManager().getFunctionContaining(focusAddress);
                out.println("### " + target[1] + " at " + focusAddress);
                out.println();
                if (focus == null || owner == null) {
                    out.println("Instruction/function not recovered.");
                    out.println();
                    continue;
                }
                out.println("- Function: " + owner.getName() + " at " + owner.getEntryPoint());
                out.println("- Focus instruction: `" + focus.toString() + "`");
                out.println();
                out.println("```asm");
                InstructionIterator window = currentProgram.getListing()
                    .getInstructions(owner.getBody(), true);
                ArrayDeque<Instruction> preceding = new ArrayDeque<>();
                boolean found = false;
                int afterCount = 0;
                while (window.hasNext()) {
                    monitor.checkCancelled();
                    Instruction ins = window.next();
                    if (!found) {
                        if (ins.getAddress().equals(focusAddress)) {
                            for (Instruction prior : preceding) {
                                out.println(prior.getAddress() + "  " + prior.toString());
                            }
                            out.println(ins.getAddress() + "  " + ins.toString() + "  ; <== focus");
                            found = true;
                        } else {
                            preceding.addLast(ins);
                            while (preceding.size() > 28) preceding.removeFirst();
                        }
                    } else {
                        out.println(ins.getAddress() + "  " + ins.toString());
                        afterCount++;
                        if (afterCount >= 36) break;
                    }
                }
                out.println("```");
                out.println();
            }

            out.println("## Direct callers and implementation of vector helpers used by the phone-panel path");
            out.println();
            out.println("| Target | Function | Entry | Direct caller | Call site |");
            out.println("|---:|---|---:|---|---:|");
            String[][] vtb2PanelVectorHelpers = {
                {"1800151c0", "three-qword vector constructor/destructor helper"},
                {"18001a840", "three-qword float-vector copy helper"},
                {"1800c0290", "generic small-state copy helper"},
                {"1800c03a0", "generic state copy helper"},
                {"18005cba0", "descriptor-to-local-buffer preparation helper"},
                {"18018518a", "native float-array copy helper"},
                {"180131220", "selector-1 VTB2 phone-panel producer/transform"},
                {"1800c3840", "alternate VTB2 phone-panel producer/transform"},
                {"180185244", "per-float phone-panel transform"}
            };
            for (String[] target : vtb2PanelVectorHelpers) {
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
                    out.printf("| %s | %s | %s | %s | %s |%n",
                        target[1], targetAddress, targetFunction == null ? "not recovered" :
                            targetFunction.getName(), caller.getName(), ref.getFromAddress());
                }
                if (callerCount == 0) {
                    out.printf("| %s | %s | %s | no direct caller recovered | - |%n",
                        target[1], targetAddress,
                        targetFunction == null ? "not recovered" : targetFunction.getName());
                }
            }
            out.println();

            out.println("## VTB2 +0xD0E part-record vector and per-part context helpers");
            out.println();
            out.println("FUN_1800d5a00 maintains the +0xD0E vector as 0x18-byte records, with one record per selected D00 part. It also creates one opaque context handle per part via FUN_1801292f0 and stores those handles in the adjacent +0xD08 pointer vector. The following helper bodies and callsites are needed to recover the record's exact data pointer, element ownership and production path.");
            out.println();
            out.println("| Address | Function | Role to verify |");
            out.println("|---:|---|---|");
            String[][] vtb2PartRecordTargets = {
                {"1800d99f0", "part-record vector reserve", "capacity/ownership"},
                {"1800b44f0", "part-record vector grow/construct", "0x18-byte record initialization"},
                {"1800b6920", "part-record range destroy/reset", "payload lifetime"},
                {"1800b0cb0", "part-record range move", "record copy/move semantics"},
                {"18000d410", "float-vector resize fill helper", "whether default values are zeroed"},
                {"1800789f0", "activation row initializer before +7 lane copy", "header/tail initialization"},
                {"1800b2650", "part context-handle vector push", "handle storage"},
                {"1801292f0", "per-part opaque context constructor", "record-to-context dependency"},
                {"180129a80", "per-part context destructor", "handle lifetime"},
                {"18012b310", "per-frame per-part lane generator/consumer", "record payload and frame phase"},
                {"18012b620", "per-state transform kernel", "lane output mutation"},
                {"18012b4a0", "carrier frame generator core", "source/transform relationship"}
            };
            for (String[] target : vtb2PartRecordTargets) {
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
                out.printf("| %s | %s | %s |%n", targetAddress,
                    targetFunction == null ? "not recovered" : targetFunction.getName(),
                    target[2]);
            }
            out.println();
            out.println("| Target | Direct caller | Caller entry | Call site |");
            out.println("|---:|---|---:|---:|");
            for (String[] target : vtb2PartRecordTargets) {
                Address targetAddress = toAddr(target[0]);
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
                    out.printf("| %s | %s | %s | %s |%n",
                        targetAddress, caller.getName(), caller.getEntryPoint(),
                        ref.getFromAddress());
                }
                if (callerCount == 0) {
                    out.printf("| %s | no direct caller recovered | - | - |%n", targetAddress);
                }
            }
            out.println();

            out.println("## VTB2 phone-panel projection state fields and producer ownership");
            out.println();
            out.println("In FUN_1800c7ad0, the +0x4B8 panel is the output of a selector-dependent projection. The float16 path uses a matrix pointer at root +0x168 and frame activations copied through root +0x1A8; the GEMM path reads projection parameters through root +0x110 and writes the panel directly. An optional source at root +0x120 is added to the panel, then byte flag +0x49 applies tanhf elementwise. The next scan tracks all four projection-related root offsets so their constructors, setters and model-tensor producers can be distinguished from same-offset fields in unrelated objects.");
            out.println();
            String[][] vtb2ProjectionFieldTargets = {
                {"1800bca40", "renderer-root constructor"},
                {"1800d5a00", "renderer-root runtime initializer"},
                {"1800cdbb0", "renderer-root copy constructor"},
                {"1800af170", "renderer-root model configuration loader"},
                {"1800af230", "renderer-root option/state setter"},
                {"1800ced10", "model configuration tensor and projection-weight loader"},
                {"180131320", "float-to-half projection-weight converter"},
                {"1800be330", "temporary model tensor value materializer"},
                {"1800c0960", "model property value lookup"},
                {"1800b6a20", "model numeric property decoder"},
                {"1800db910", "projection tensor property-key resolver"},
                {"1800dbad0", "projection branch option-key resolver"},
                {"1800e7320", "projection tensor key resolver"},
                {"1800dc260", "required model property presence check"},
                {"18007b870", "activation/vector workspace resize helper"},
                {"180131fa0", "renderer state producer candidate"},
                {"18008e350", "render-context and model descriptor builder"},
                {"180068190", "named VTMG projection descriptor loader"},
                {"180064670", "named VTMG projection descriptor constructor"},
                {"180056d60", "generic pre-projection context constructor"}
            };
            out.println("| Target | Function | Entry |");
            out.println("|---:|---|---:|");
            for (String[] target : vtb2ProjectionFieldTargets) {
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
                out.printf("| %s at %s | %s | %s |%n", target[1], targetAddress,
                    targetFunction == null ? "not recovered" : targetFunction.getName(),
                    targetFunction == null ? "-" : targetFunction.getEntryPoint());
            }
            out.println();
            out.println("| Target | Direct caller | Caller entry | Call site |");
            out.println("|---:|---|---:|---:|");
            for (String[] target : vtb2ProjectionFieldTargets) {
                Address targetAddress = toAddr(target[0]);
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
                    out.printf("| %s at %s | %s | %s | %s |%n",
                        target[1], targetAddress, caller.getName(),
                        caller.getEntryPoint(), ref.getFromAddress());
                }
                if (callerCount == 0) {
                    out.printf("| %s at %s | no direct caller recovered | - | - |%n",
                        target[1], targetAddress);
                }
            }
            out.println();

            out.println("### Whole-program candidate accesses to projection-state offsets");
            out.println();
            out.println("| Address | Function | Entry | Access | Displacement | Operand | Instruction |");
            out.println("|---:|---|---:|---|---:|---|---|");
            long[] vtb2ProjectionOffsets = {0x110L, 0x120L, 0x168L, 0x1a8L};
            LinkedHashMap<String, Integer> vtb2ProjectionAccessCounts = new LinkedHashMap<>();
            int vtb2ProjectionAccessCount = 0;
            InstructionIterator vtb2ProjectionInstructions =
                currentProgram.getListing().getInstructions(
                    currentProgram.getMemory().getAllInitializedAddressSet(), true);
            while (vtb2ProjectionInstructions.hasNext()) {
                monitor.checkCancelled();
                Instruction ins = vtb2ProjectionInstructions.next();
                Function containing = currentProgram.getFunctionManager()
                    .getFunctionContaining(ins.getAddress());
                if (containing == null) continue;
                String mnemonic = ins.getMnemonicString().toUpperCase();
                for (int operandIndex = 0; operandIndex < ins.getNumOperands(); operandIndex++) {
                    boolean hasRegister = false;
                    long matchedOffset = -1L;
                    Object[] objects = ins.getOpObjects(operandIndex);
                    for (Object object : objects) {
                        if (object instanceof ghidra.program.model.lang.Register) {
                            hasRegister = true;
                        } else if (object instanceof ghidra.program.model.scalar.Scalar) {
                            long value = ((ghidra.program.model.scalar.Scalar)object)
                                .getUnsignedValue();
                            for (long candidate : vtb2ProjectionOffsets) {
                                if (value == candidate) {
                                    matchedOffset = candidate;
                                    break;
                                }
                            }
                        }
                    }
                    if (!hasRegister || matchedOffset < 0 ||
                        isStackFrameDisplacement(containing, ins, matchedOffset)) continue;
                    String access;
                    if ("LEA".equals(mnemonic)) {
                        access = "ADDRESS";
                    } else if (operandIndex > 0) {
                        access = "READ";
                    } else if (mnemonic.startsWith("CMP") || mnemonic.startsWith("TEST") ||
                        mnemonic.startsWith("BT")) {
                        access = "READ";
                    } else if (mnemonic.startsWith("MOV") || mnemonic.startsWith("STOS") ||
                        mnemonic.startsWith("XCHG")) {
                        access = "WRITE";
                    } else {
                        access = "READ/WRITE?";
                    }
                    String countKey = containing.getName() + "@" + containing.getEntryPoint() +
                        " +0x" + Long.toHexString(matchedOffset) + " " + access;
                    vtb2ProjectionAccessCounts.put(countKey,
                        vtb2ProjectionAccessCounts.getOrDefault(countKey, 0) + 1);
                    vtb2ProjectionAccessCount++;
                    if (vtb2ProjectionAccessCount <= 1600) {
                        out.printf("| %s | %s | %s | %s | +0x%x | %s | %s |%n",
                            ins.getAddress(), containing.getName(), containing.getEntryPoint(),
                            access, matchedOffset,
                            ins.getDefaultOperandRepresentation(operandIndex).replace("|", "\\|"),
                            ins.toString().replace("|", "\\|"));
                    }
                }
            }
            out.println();
            out.println("- Total candidate projection-field accesses: " + vtb2ProjectionAccessCount);
            out.println();
            out.println("| Function / field / access | Count |");
            out.println("|---|---:|");
            for (Map.Entry<String, Integer> entry : vtb2ProjectionAccessCounts.entrySet()) {
                out.printf("| %s | %d |%n", entry.getKey(), entry.getValue());
            }
            if (vtb2ProjectionAccessCount > 1600) {
                out.println();
                out.println("Only the first 1600 matching operands are listed; grouped counts include all matches.");
            }
            out.println();

            out.println("## VSM Func_92864e29 -> VTB2 render-wrapper argument handoff");
            out.println();
            out.println("The VTB2 core receives its fourth argument as the current projection activation pointer. FUN_1800aec40 forwards four values to FUN_1800c7ad0; the wrapper FUN_180126c20 constructs that call record, and its caller includes the VSM-facing Func_92864e29 provider. Preserve callsite register/stack setup to recover which provider frame buffer is forwarded as the activation, rather than inferring it from decompiler parameter types.");
            out.println();
            out.println("| Target | Direct caller | Entry | Call site |");
            out.println("|---:|---|---:|---:|");
            String[][] vtb2ActivationHandoffTargets = {
                {"180126c20", "public VTB2 renderer wrapper"},
                {"1800aec40", "render-root argument forwarding helper"},
                {"1800c7ad0", "active VTB2 Dense/sequence core"}
            };
            for (String[] target : vtb2ActivationHandoffTargets) {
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
                while (refs.hasNext()) {
                    monitor.checkCancelled();
                    Reference ref = refs.next();
                    if (!ref.getReferenceType().isCall()) continue;
                    Function caller = currentProgram.getFunctionManager()
                        .getFunctionContaining(ref.getFromAddress());
                    if (caller == null) continue;
                    if (!selected.containsKey(caller.getEntryPoint()) &&
                        selected.size() < MAX_FUNCTIONS) {
                        selected.put(caller.getEntryPoint(), caller);
                        queue.addLast(new Work(caller, 0));
                    }
                    out.printf("| %s at %s | %s | %s | %s |%n",
                        target[1], targetAddress, caller.getName(),
                        caller.getEntryPoint(), ref.getFromAddress());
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
                                while (preceding.size() > 240) preceding.removeFirst();
                            }
                        } else {
                            out.println(ins.getAddress() + "  " + ins.toString());
                            afterCallsite++;
                            if (afterCallsite >= 16) break;
                        }
                    }
                    out.println("```");
                    out.println();
                }
            }
            out.println();

            out.println("## VTB2 activation and phone-panel function ABI storage");
            out.println();
            out.println("This section prints Ghidra's recovered calling convention and parameter VariableStorage for the wrapper chain and the half/GEMM panel functions. Use this together with the instruction windows above: decompiler parameter ordinals are not treated as proven register assignments until the storage agrees with the callsite.");
            out.println();
            out.println("| Function | Entry | Calling convention | Parameter ordinal | Name | Type | Storage |");
            out.println("|---|---:|---|---:|---|---|---|");
            String[] vtb2AbiFunctions = {
                "1800925f0", // Func_92864e29 S5API block render entry
                "180126c20",
                "1800aec40",
                "1800c7ad0",
                "180131220",
                "1800c3840",
                "180131320"
            };
            for (String hex : vtb2AbiFunctions) {
                monitor.checkCancelled();
                Function function = currentProgram.getFunctionManager().getFunctionAt(toAddr(hex));
                if (function == null) {
                    function = currentProgram.getFunctionManager()
                        .getFunctionContaining(toAddr(hex));
                }
                if (function == null) continue;
                String convention = function.getCallingConventionName();
                ghidra.program.model.listing.Parameter[] parameters =
                    function.getParameters();
                if (parameters.length == 0) {
                    out.printf("| %s | %s | %s | - | - | - | - |%n",
                        function.getName(), function.getEntryPoint(), convention);
                } else {
                    for (ghidra.program.model.listing.Parameter parameter : parameters) {
                        out.printf("| %s | %s | %s | %d | %s | %s | %s |%n",
                            function.getName(), function.getEntryPoint(), convention,
                            parameter.getOrdinal(), parameter.getName(),
                            parameter.getDataType().getDisplayName(),
                            parameter.getVariableStorage().toString().replace("|", "\\|"));
                    }
                }
            }
            out.println();

            out.println("## VSM activation lane-A producer and event-to-row conversion");
            out.println();
            out.println("Func_133d38ab writes the first K-wide lane at row +7 from the buffer produced by FUN_18003ab70. The row metadata comes from the 0x28-byte event descriptors after conversion into 0x38-byte internal records and expansion into 0x84-byte frame records. Trace the direct producers, their caller edges and exact callsite register/stack windows before assigning semantic names to lane A or its header.");
            out.println();
            String[][] vsmLaneAProducerTargets = {
                {"180084040", "Func_133d38ab provider callback"},
                {"18003ab70", "lane-A frame-data producer"},
                {"18006f300", "event-sequence to 0x84-byte frame-record expansion"},
                {"180007a90", "sorted 0x38-byte internal sequence builder"},
                {"180007ec0", "secondary internal sequence transform"},
                {"180074f70", "frame-local state extraction helper"},
                {"18003f4b0", "frame-local state copy/transform helper"},
                {"1800789f0", "lane-B cosine-window producer"}
            };
            out.println("| Target | Function | Entry | Direct caller | Caller entry | Call site |");
            out.println("|---:|---|---:|---|---:|---:|");
            for (String[] target : vsmLaneAProducerTargets) {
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
                                while (preceding.size() > 160) preceding.removeFirst();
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
                    out.printf("| %s at %s | %s | %s | no direct caller recovered | - | - |%n",
                        target[1], targetAddress,
                        targetFunction == null ? "not recovered" : targetFunction.getName(),
                        targetFunction == null ? "-" : targetFunction.getEntryPoint());
                }
            }
            out.println();

            out.println("## Spectral output and transform-state construction cross-references");
            out.println();
            out.println("| Target address | Recovered target | Direct caller | Call site |");
            out.println("|---:|---|---|---:|");
            String[][] spectralTargets = {
                {"18012c740", "spectral output and overlap-add"},
                {"18012c730", "render-state frame-validity setter"},
                {"180040630", "real FFT wrapper"},
                {"1800c7ad0", "S5API render-state forward path"},
                {"18012b150", "excitation frame forward transform"},
                {"18012b140", "carrier-generator wrapper (calls FUN_18012b4a0)"},
                {"18012b320", "alternate carrier-generator wrapper"},
                {"18012b4a0", "native carrier frame generator core"},
                {"18012b620", "per-state carrier transform kernel"},
                {"18012bb30", "batched/vectorized carrier transform kernel"},
                {"180127720", "native uniform random conversion used by excitation"},
                {"180127a40", "native random-state initializer"},
                {"18012b330", "carrier transform-state dispatch loop"},
                {"180129190", "noise generator state constructor"},
                {"180129450", "noise generator state destructor"},
                {"1800db6c0", "render-state carrier frame buffer allocator"},
                {"18012ac30", "transform-state copy assignment"},
                {"18012b470", "render-state transform feature copy A"},
                {"18012b450", "render-state transform feature copy B"},
                {"18004e580", "FFT plan builder"},
                {"18004e620", "FFT plan table setup"},
                {"18002ace0", "FFT plan state initialization"},
                {"180010110", "FFT execution-plan allocator"},
                {"18007d700", "inverse scalar FFT core"},
                {"18007fca0", "forward scalar FFT core"},
                {"180128c40", "transform-state constructor"},
                {"180129240", "transform-state allocator"},
                {"1800bca40", "render-state root initializer"},
                {"1800af170", "render-state model configuration loader"},
                {"1800af230", "render-state option setter"},
                {"180126940", "public render-state wrapper allocator"}
            };
            int spectralReferenceCount = 0;
            for (String[] target : spectralTargets) {
                Address targetAddress = toAddr(target[0]);
                Function targetFunction =
                    currentProgram.getFunctionManager().getFunctionAt(targetAddress);
                if (targetFunction == null) {
                    targetFunction = currentProgram.getFunctionManager()
                        .getFunctionContaining(targetAddress);
                }
                ReferenceIterator targetRefs =
                    currentProgram.getReferenceManager().getReferencesTo(targetAddress);
                while (targetRefs.hasNext()) {
                    Reference ref = targetRefs.next();
                    if (!ref.getReferenceType().isCall()) continue;
                    Function caller = currentProgram.getFunctionManager()
                        .getFunctionContaining(ref.getFromAddress());
                    if (caller == null) continue;
                    spectralReferenceCount++;
                    out.printf("| %s (%s) | %s | %s at %s | %s |%n",
                        targetAddress,
                        targetFunction == null ? "not recovered" : targetFunction.getName(),
                        target[1], caller.getName(), caller.getEntryPoint(), ref.getFromAddress());
                }
            }
            if (spectralReferenceCount == 0) {
                out.println("| - | - | no direct callers recovered | - |");
            }
            out.println();

            out.println("## Phone-feature descriptor and category-context cross-references");
            out.println();
            out.println("| Target address | Recovered target | Direct caller | Call site |");
            out.println("|---:|---|---|---:|");
            String[][] phoneTargets = {
                {"180011680", "phone context subobject initializer A"},
                {"180011e80", "phone context subobject initializer B"},
                {"180013410", "phone feature context constructor"},
                {"180013830", "large DSP state subobject constructor (lVar7 + 0xE8)"},
                {"180013c00", "adjacent large DSP state subobject constructor"},
                {"180012030", "alternate feature context constructor"},
                {"1800591d0", "render phone/feature configuration loader"},
                {"180050aa0", "render-context scalar and feature configuration copier"},
                {"18005a980", "render-context configuration caller"},
                {"180032750", "phone-category context map initializer"},
                {"18006c520", "phone-category label-to-index builder"},
                {"18003ab70", "timed-phone event feature-row builder"},
                {"18006c720", "phone feature matrix core"},
                {"180085d10", "Func_417eec3e export passing param_1 + 0xD0"}
            };
            int phoneReferenceCount = 0;
            for (String[] target : phoneTargets) {
                Address targetAddress = toAddr(target[0]);
                Function targetFunction =
                    currentProgram.getFunctionManager().getFunctionAt(targetAddress);
                if (targetFunction == null) {
                    targetFunction = currentProgram.getFunctionManager()
                        .getFunctionContaining(targetAddress);
                }
                ReferenceIterator refs =
                    currentProgram.getReferenceManager().getReferencesTo(targetAddress);
                while (refs.hasNext()) {
                    Reference ref = refs.next();
                    if (!ref.getReferenceType().isCall()) continue;
                    Function caller = currentProgram.getFunctionManager()
                        .getFunctionContaining(ref.getFromAddress());
                    if (caller == null) continue;
                    phoneReferenceCount++;
                    out.printf("| %s (%s) | %s | %s at %s | %s |%n",
                        targetAddress,
                        targetFunction == null ? "not recovered" : targetFunction.getName(),
                        target[1], caller.getName(), caller.getEntryPoint(), ref.getFromAddress());
                }
            }
            if (phoneReferenceCount == 0) {
                out.println("| - | - | no direct callers recovered | - |");
            }
            out.println();

            out.println("## Phone descriptor constructor decompilation targets");
            out.println();
            out.println("The following constructors are explicitly retained in the function closure above,");
            out.println("even when their callers are outside the generic bounded call-graph expansion:");
            out.println();
            out.println("- FUN_180011680: phone feature context subobject initializer");
            out.println("- FUN_180011e80: alternate feature context subobject initializer");
            out.println("- FUN_180013410 / FUN_180012030: owning context constructors");
            out.println("- FUN_1800591d0 / FUN_180050aa0: caller-side descriptor configuration");
            out.println("- FUN_18005a980 / FUN_180032750: upstream config and category-map callers");
            out.println();

            out.println("## Multi-part modulation and per-frame buffer callsites");
            out.println();
            out.println("| Target | Caller | Call site |");
            out.println("|---:|---|---:|");
            String[] modulationTargets = {"1800c3930", "1800c4080", "1800c39f0"};
            for (String targetHex : modulationTargets) {
                Address targetAddress = toAddr(targetHex);
                Function targetFunction =
                    currentProgram.getFunctionManager().getFunctionAt(targetAddress);
                if (targetFunction == null) {
                    targetFunction = currentProgram.getFunctionManager()
                        .getFunctionContaining(targetAddress);
                }
                ReferenceIterator refs =
                    currentProgram.getReferenceManager().getReferencesTo(targetAddress);
                int count = 0;
                while (refs.hasNext()) {
                    Reference ref = refs.next();
                    if (!ref.getReferenceType().isCall()) continue;
                    Function caller = currentProgram.getFunctionManager()
                        .getFunctionContaining(ref.getFromAddress());
                    if (caller == null) continue;
                    count++;
                    out.printf("| %s (%s) | %s at %s | %s |%n",
                        targetAddress,
                        targetFunction == null ? "not recovered" : targetFunction.getName(),
                        caller.getName(), caller.getEntryPoint(), ref.getFromAddress());
                }
                if (count == 0) out.printf("| %s | no direct caller recovered | - |%n", targetAddress);
            }
            out.println();

            Function modulationCaller =
                currentProgram.getFunctionManager().getFunctionAt(toAddr("1800c7ad0"));
            if (modulationCaller != null) {
                // Keep the excitation write and both provider-copy callsites
                // beside the output-head calls. These windows recover the
                // caller-owned destination pointers for the two float vectors.
                String[] modulationCallTargets = {
                    "1800c3930", "1800c39f0", "1800c4080",
                    "18012b150", "18012b470", "18012b450"
                };
                for (String targetHex : modulationCallTargets) {
                    Address targetAddress = toAddr(targetHex);
                    out.println("### FUN_1800c7ad0 call instruction to " + targetAddress);
                    out.println();
                    InstructionIterator instructions =
                        currentProgram.getListing().getInstructions(modulationCaller.getBody(), true);
                    ArrayDeque<Instruction> preceding = new ArrayDeque<>();
                    int count = 0;
                    while (instructions.hasNext()) {
                        monitor.checkCancelled();
                        Instruction ins = instructions.next();
                        boolean match = false;
                        for (Reference ref : ins.getReferencesFrom()) {
                            if (ref.getReferenceType().isCall() &&
                                ref.getToAddress().equals(targetAddress)) {
                                match = true;
                                break;
                            }
                        }
                        if (match) {
                            count++;
                            out.println("Callsite: " + ins.getAddress());
                            out.println("~~~asm");
                            for (Instruction prior : preceding) {
                                out.println(prior.getAddress() + "  " + prior.toString());
                            }
                            out.println(ins.getAddress() + "  " + ins.toString());
                            out.println("~~~");
                            out.println();
                        }
                        preceding.addLast(ins);
                        while (preceding.size() > 64) preceding.removeFirst();
                    }
                    if (count == 0) out.println("- No direct call instruction recovered in FUN_1800c7ad0.");
                    out.println();
                }
            }

            out.println("## Residual state-record lifecycle direct callers");
            out.println();
            out.println("This cross-reference table scans direct call references throughout the imported S5API program, not only the bounded render hot-path closure.");
            out.println();
            out.println("| Target address | Lifecycle helper | Direct caller | Caller entry | Call site |");
            out.println("|---:|---|---|---:|---:|");
            String[][] residualLifecycleTargets = {
                {"1800bbcc0", "0x88-byte state-record copy constructor"},
                {"1800c05e0", "0x88-byte state-record copy assignment"},
                {"1800be930", "0x88-byte state-record destructor"},
                {"1800be9f0", "state-record nested-array cleanup"}
            };
            for (String[] target : residualLifecycleTargets) {
                Address targetAddress = toAddr(target[0]);
                Function targetFunction =
                    currentProgram.getFunctionManager().getFunctionAt(targetAddress);
                if (targetFunction == null) {
                    targetFunction = currentProgram.getFunctionManager()
                        .getFunctionContaining(targetAddress);
                }
                ReferenceIterator refs =
                    currentProgram.getReferenceManager().getReferencesTo(targetAddress);
                int count = 0;
                while (refs.hasNext()) {
                    monitor.checkCancelled();
                    Reference ref = refs.next();
                    if (!ref.getReferenceType().isCall()) continue;
                    Function caller = currentProgram.getFunctionManager()
                        .getFunctionContaining(ref.getFromAddress());
                    if (caller == null) continue;
                    count++;
                    out.printf("| %s (%s) | %s | %s | %s | %s |%n",
                        targetAddress,
                        targetFunction == null ? "not recovered" : targetFunction.getName(),
                        target[1], caller.getName(), caller.getEntryPoint(), ref.getFromAddress());
                }
                if (count == 0) {
                    out.printf("| %s | %s | no direct callers recovered | - | - |%n",
                        targetAddress, target[1]);
                }
            }
            out.println();

            out.println("## Candidate reads and writes to residual-state array descriptor offsets");
            out.println();
            out.println("This whole-program scan reports all non-stack memory operands containing exact positive displacement +0x70, +0x78 or +0x80. Destination-operand matches are write/RMW candidates; source-operand matches are read candidates; LEA matches only form addresses. Each base register still needs to be traced to a 0x88-byte residual-state record before assigning a field meaning.");
            out.println();
            out.println("| Address | Function | Entry | Access | Displacement | Operand | Instruction |");
            out.println("|---:|---|---:|---|---:|---|---|");
            Map<String, Integer> residualFieldAccessCounts = new LinkedHashMap<>();
            int residualFieldAccessCount = 0;
            InstructionIterator allProgramInstructions =
                currentProgram.getListing().getInstructions(true);
            while (allProgramInstructions.hasNext()) {
                monitor.checkCancelled();
                Instruction ins = allProgramInstructions.next();
                String assembly = ins.toString();
                String lowerAssembly = assembly.toLowerCase();
                int firstSpace = lowerAssembly.indexOf(' ');
                String mnemonic = firstSpace >= 0
                    ? lowerAssembly.substring(0, firstSpace)
                    : lowerAssembly;
                String[] operands = assembly.split(",");
                Function containing = currentProgram.getFunctionManager()
                    .getFunctionContaining(ins.getAddress());
                if (containing == null) continue;
                for (int operandIndex = 0; operandIndex < operands.length; operandIndex++) {
                    String operand = operands[operandIndex].toLowerCase();
                    if (!operand.contains("[") ||
                        operand.contains("[rsp") || operand.contains("[rbp")) continue;
                    String displacement = null;
                    if (operand.matches(".*\\+\\s*0x70(?![0-9a-f]).*")) {
                        displacement = "+0x70";
                    } else if (operand.matches(".*\\+\\s*0x78(?![0-9a-f]).*")) {
                        displacement = "+0x78";
                    } else if (operand.matches(".*\\+\\s*0x80(?![0-9a-f]).*")) {
                        displacement = "+0x80";
                    }
                    if (displacement == null) continue;
                    String access;
                    if ("lea".equals(mnemonic)) {
                        access = "ADDRESS";
                    } else if (operandIndex > 0) {
                        access = "READ";
                    } else if (mnemonic.startsWith("cmp") || mnemonic.startsWith("test") ||
                        mnemonic.startsWith("bt")) {
                        access = "READ";
                    } else if (mnemonic.startsWith("mov") || mnemonic.startsWith("stos") ||
                        mnemonic.startsWith("xchg")) {
                        access = "WRITE";
                    } else {
                        access = "READ/WRITE?";
                    }
                    String functionKey = containing.getName() + "@" + containing.getEntryPoint();
                    residualFieldAccessCounts.put(functionKey,
                        residualFieldAccessCounts.getOrDefault(functionKey, 0) + 1);
                    residualFieldAccessCount++;
                    if (residualFieldAccessCount <= 1000) {
                        out.printf("| %s | %s | %s | %s | %s | %s | %s |%n",
                            ins.getAddress(), containing.getName(), containing.getEntryPoint(),
                            access, displacement, operands[operandIndex].replace("|", "\\|"),
                            assembly.replace("|", "\\|"));
                    }
                }
            }
            out.println();
            out.println("- Total candidate memory accesses: " + residualFieldAccessCount);
            out.println();
            out.println("| Function | Candidate accesses |");
            out.println("|---|---:|");
            for (Map.Entry<String, Integer> entry : residualFieldAccessCounts.entrySet()) {
                out.printf("| %s | %d |%n", entry.getKey(), entry.getValue());
            }
            if (residualFieldAccessCount > 1000) {
                out.println();
                out.println("Only the first 1000 candidate operands are listed above; per-function counts include all matches.");
            }
            out.println();

            out.println("## VTB2 prebuilt sequence-input vector provenance scan");
            out.println();
            out.println("FUN_1800c1a30 copies its starting tensor from the first pointer stored at render-state +0x380. FUN_1800becd0 destroys adjacent vector-like members at +0x368, +0x380 and +0x398 through FUN_1800daae0. This whole-program instruction scan reports candidate reads, writes and address formation for those exact offsets. It does not by itself prove the base register is the same render-state object; each candidate must be traced through its caller.");
            out.println();
            out.println("| Address | Function | Entry | Access | Displacement | Operand | Instruction |");
            out.println("|---:|---|---:|---|---:|---|---|");
            String[] vtb2InputOffsets = {"+0x368", "+0x380", "+0x398"};
            LinkedHashMap<String, Integer> vtb2InputAccessCounts = new LinkedHashMap<>();
            int vtb2InputAccessCount = 0;
            InstructionIterator vtb2InputScan =
                currentProgram.getListing().getInstructions(true);
            while (vtb2InputScan.hasNext()) {
                monitor.checkCancelled();
                Instruction ins = vtb2InputScan.next();
                String assembly = ins.toString();
                String lowerAssembly = assembly.toLowerCase();
                int firstSpace = lowerAssembly.indexOf(' ');
                String mnemonic = firstSpace >= 0
                    ? lowerAssembly.substring(0, firstSpace)
                    : lowerAssembly;
                String[] operands = assembly.split(",");
                Function containing = currentProgram.getFunctionManager()
                    .getFunctionContaining(ins.getAddress());
                if (containing == null) continue;
                for (int operandIndex = 0; operandIndex < operands.length; operandIndex++) {
                    String operand = operands[operandIndex].toLowerCase();
                    if (!operand.contains("[") ||
                        operand.contains("[rsp") || operand.contains("[rbp")) continue;
                    String displacement = null;
                    for (String candidate : vtb2InputOffsets) {
                        if (operand.matches(".*\\+\\s*" + candidate.substring(1) +
                            "(?![0-9a-f]).*")) {
                            displacement = candidate;
                            break;
                        }
                    }
                    if (displacement == null) continue;
                    String access;
                    if ("lea".equals(mnemonic)) {
                        access = "ADDRESS";
                    } else if (operandIndex > 0) {
                        access = "READ";
                    } else if (mnemonic.startsWith("cmp") || mnemonic.startsWith("test") ||
                        mnemonic.startsWith("bt")) {
                        access = "READ";
                    } else if (mnemonic.startsWith("mov") || mnemonic.startsWith("stos") ||
                        mnemonic.startsWith("xchg")) {
                        access = "WRITE";
                    } else {
                        access = "READ/WRITE?";
                    }
                    String functionKey = containing.getName() + "@" + containing.getEntryPoint();
                    String countKey = functionKey + " " + displacement + " " + access;
                    vtb2InputAccessCounts.put(countKey,
                        vtb2InputAccessCounts.getOrDefault(countKey, 0) + 1);
                    vtb2InputAccessCount++;
                    if (vtb2InputAccessCount <= 1200) {
                        out.printf("| %s | %s | %s | %s | %s | %s | %s |%n",
                            ins.getAddress(), containing.getName(), containing.getEntryPoint(),
                            access, displacement, operands[operandIndex].replace("|", "\\|"),
                            assembly.replace("|", "\\|"));
                    }
                }
            }
            out.println();
            out.println("- Total candidate memory accesses: " + vtb2InputAccessCount);
            out.println();
            out.println("| Function / offset / access | Count |");
            out.println("|---|---:|");
            for (Map.Entry<String, Integer> entry : vtb2InputAccessCounts.entrySet()) {
                out.printf("| %s | %d |%n", entry.getKey(), entry.getValue());
            }
            if (vtb2InputAccessCount > 1200) {
                out.println();
                out.println("Only the first 1200 matching operands are listed above; grouped counts include all matches.");
            }
            out.println();

            out.println("## Direct callers of the VTB2 input-vector destructor");
            out.println();
            out.println("| Caller | Entry | Call site |");
            out.println("|---|---:|---:|");
            Address inputVectorDestructor = toAddr("1800daae0");
            ReferenceIterator inputVectorDestructorRefs =
                currentProgram.getReferenceManager().getReferencesTo(inputVectorDestructor);
            int inputVectorDestructorCallerCount = 0;
            while (inputVectorDestructorRefs.hasNext()) {
                monitor.checkCancelled();
                Reference ref = inputVectorDestructorRefs.next();
                if (!ref.getReferenceType().isCall()) continue;
                Function caller = currentProgram.getFunctionManager()
                    .getFunctionContaining(ref.getFromAddress());
                if (caller == null) continue;
                inputVectorDestructorCallerCount++;
                out.printf("| %s | %s | %s |%n",
                    caller.getName(), caller.getEntryPoint(), ref.getFromAddress());
            }
            if (inputVectorDestructorCallerCount == 0) {
                out.println("| No direct caller recovered | - | - |");
            }
            out.println();

            out.println("## VTB2 active input tensor pointer field (+0x4B8) access scan");
            out.println();
            out.println("In FUN_1800c7ad0, param_1 is an int-pointer view of the renderer state. The source feature tensor is read from *(void **)(param_1 + 0x12e), i.e. byte displacement +0x4B8, then appended to the staged feature matrix before Dense. This scan finds candidate whole-program accesses to that pointer slot; the register base must still be proven to be the same renderer-state object.");
            out.println();
            out.println("| Address | Function | Entry | Access | Displacement | Operand | Instruction |");
            out.println("|---:|---|---:|---|---:|---|---|");
            int vtb2SourcePointerCount = 0;
            LinkedHashMap<String, Integer> vtb2SourcePointerOwners = new LinkedHashMap<>();
            InstructionIterator vtb2SourcePointerScan =
                currentProgram.getListing().getInstructions(true);
            while (vtb2SourcePointerScan.hasNext()) {
                monitor.checkCancelled();
                Instruction ins = vtb2SourcePointerScan.next();
                String assembly = ins.toString();
                String lowerAssembly = assembly.toLowerCase();
                int firstSpace = lowerAssembly.indexOf(' ');
                String mnemonic = firstSpace >= 0
                    ? lowerAssembly.substring(0, firstSpace)
                    : lowerAssembly;
                String[] operands = assembly.split(",");
                Function containing = currentProgram.getFunctionManager()
                    .getFunctionContaining(ins.getAddress());
                if (containing == null) continue;
                for (int operandIndex = 0; operandIndex < operands.length; operandIndex++) {
                    String operand = operands[operandIndex].toLowerCase();
                    if (!operand.contains("[") ||
                        operand.contains("[rsp") || operand.contains("[rbp") ||
                        !operand.matches(".*\\+\\s*0x4b8(?![0-9a-f]).*")) continue;
                    String access;
                    if ("lea".equals(mnemonic)) {
                        access = "ADDRESS";
                    } else if (operandIndex > 0) {
                        access = "READ";
                    } else if (mnemonic.startsWith("cmp") || mnemonic.startsWith("test") ||
                        mnemonic.startsWith("bt")) {
                        access = "READ";
                    } else if (mnemonic.startsWith("mov") || mnemonic.startsWith("stos") ||
                        mnemonic.startsWith("xchg")) {
                        access = "WRITE";
                    } else {
                        access = "READ/WRITE?";
                    }
                    String ownerKey = containing.getName() + "@" + containing.getEntryPoint() + " " + access;
                    vtb2SourcePointerOwners.put(ownerKey,
                        vtb2SourcePointerOwners.getOrDefault(ownerKey, 0) + 1);
                    vtb2SourcePointerCount++;
                    if (vtb2SourcePointerCount <= 600) {
                        out.printf("| %s | %s | %s | %s | +0x4B8 | %s | %s |%n",
                            ins.getAddress(), containing.getName(), containing.getEntryPoint(),
                            access, operands[operandIndex].replace("|", "\\|"),
                            assembly.replace("|", "\\|"));
                    }
                }
            }
            out.println();
            out.println("- Total candidate pointer-slot accesses: " + vtb2SourcePointerCount);
            out.println();
            out.println("| Function / access | Count |");
            out.println("|---|---:|");
            for (Map.Entry<String, Integer> entry : vtb2SourcePointerOwners.entrySet()) {
                out.printf("| %s | %d |%n", entry.getKey(), entry.getValue());
            }
            if (vtb2SourcePointerCount > 600) {
                out.println();
                out.println("Only the first 600 matching operands are listed above; grouped counts include all matches.");
            }
            out.println();

            out.println("## Transform-state vector members and count-field access scan");
            out.println();
            out.println("The transform-state copy helper FUN_18012AC30 treats +0x1400, +0x1418, +0x1450, +0x1468 and +0x1480 as adjacent 24-byte vector-like members. This scan finds every function with a non-stack memory operand at any of those offsets, then lists accesses to those members and +0x40 in the same functions. READ/WRITE labels are instruction-level candidates only; the base register still requires pointer-provenance review.");
            out.println();
            out.println("| Address | Function | Entry | Access | Displacement | Operand | Instruction |");
            out.println("|---:|---|---:|---|---:|---|---|");
            LinkedHashMap<Address, Function> transformFieldOwners = new LinkedHashMap<>();
            InstructionIterator transformFieldScan =
                currentProgram.getListing().getInstructions(true);
            while (transformFieldScan.hasNext()) {
                monitor.checkCancelled();
                Instruction ins = transformFieldScan.next();
                Function containing = currentProgram.getFunctionManager()
                    .getFunctionContaining(ins.getAddress());
                if (containing == null) continue;
                for (String rawOperand : ins.toString().split(",")) {
                    String operand = rawOperand.toLowerCase();
                    if (!operand.contains("[") ||
                        operand.contains("[rsp") || operand.contains("[rbp")) continue;
                    if (operand.matches(".*\\+\\s*(0x1400|0x1418|0x1450|0x1468|0x1480)(?![0-9a-f]).*")) {
                        transformFieldOwners.put(containing.getEntryPoint(), containing);
                    }
                }
            }
            int transformFieldAccessCount = 0;
            for (Function owner : transformFieldOwners.values()) {
                InstructionIterator ownerInstructions =
                    currentProgram.getListing().getInstructions(owner.getBody(), true);
                while (ownerInstructions.hasNext()) {
                    monitor.checkCancelled();
                    Instruction ins = ownerInstructions.next();
                    String assembly = ins.toString();
                    String lowerAssembly = assembly.toLowerCase();
                    int firstSpace = lowerAssembly.indexOf(' ');
                    String mnemonic = firstSpace >= 0
                        ? lowerAssembly.substring(0, firstSpace)
                        : lowerAssembly;
                    String[] operands = assembly.split(",");
                    for (int operandIndex = 0; operandIndex < operands.length; operandIndex++) {
                        String operand = operands[operandIndex].toLowerCase();
                        if (!operand.contains("[") ||
                            operand.contains("[rsp") || operand.contains("[rbp")) continue;
                        String displacement = null;
                        if (operand.matches(".*\\+\\s*0x1400(?![0-9a-f]).*")) {
                            displacement = "+0x1400";
                        } else if (operand.matches(".*\\+\\s*0x1418(?![0-9a-f]).*")) {
                            displacement = "+0x1418";
                        } else if (operand.matches(".*\\+\\s*0x1450(?![0-9a-f]).*")) {
                            displacement = "+0x1450";
                        } else if (operand.matches(".*\\+\\s*0x1468(?![0-9a-f]).*")) {
                            displacement = "+0x1468";
                        } else if (operand.matches(".*\\+\\s*0x1480(?![0-9a-f]).*")) {
                            displacement = "+0x1480";
                        } else if (operand.matches(".*\\+\\s*0x40(?![0-9a-f]).*")) {
                            displacement = "+0x40";
                        }
                        if (displacement == null) continue;
                        String access;
                        if ("lea".equals(mnemonic)) {
                            access = "ADDRESS";
                        } else if (operandIndex > 0 ||
                            mnemonic.startsWith("cmp") || mnemonic.startsWith("test") ||
                            mnemonic.startsWith("bt")) {
                            access = "READ";
                        } else if (mnemonic.startsWith("mov") || mnemonic.startsWith("stos") ||
                            mnemonic.startsWith("xchg")) {
                            access = "WRITE";
                        } else {
                            access = "READ/WRITE?";
                        }
                        transformFieldAccessCount++;
                        if (transformFieldAccessCount <= 3000) {
                            out.printf("| %s | %s | %s | %s | %s | %s | %s |%n",
                                ins.getAddress(), owner.getName(), owner.getEntryPoint(),
                                access, displacement, operands[operandIndex].replace("|", "\\|"),
                                assembly.replace("|", "\\|"));
                        }
                    }
                }
            }
            out.println();
            out.println("- Functions with a vector-member access: " + transformFieldOwners.size());
            out.println("- Vector-member / same-function +0x40 candidate accesses: " + transformFieldAccessCount);
            if (transformFieldAccessCount > 3000) {
                out.println("- Only the first 3000 candidate accesses are listed.");
            }
            out.println();

            out.println("## Nested excitation-state vector-relative access scan");
            out.println();
            out.println("The nested excitation state is passed to FUN_180127A40/FUN_18012AD70 at transform-root +0x40. Its owned vectors are therefore addressed as nested byte offsets +0x13C0/+0x13D8, not absolute root offsets +0x1400/+0x1418. This whole-module scan lists every non-stack instruction operand at the six words forming those two three-pointer ranges. READ/WRITE labels are instruction-level candidates; distinguish base pointers by following each function's incoming object argument.");
            out.println();
            out.println("| Address | Function | Entry | Access | Nested displacement | Operand | Instruction |");
            out.println("|---:|---|---:|---|---:|---|---|");
            String[] nestedVectorOffsets = {
                "+0x13c0", "+0x13c8", "+0x13d0",
                "+0x13d8", "+0x13e0", "+0x13e8"
            };
            LinkedHashMap<Address, Function> nestedVectorOwners = new LinkedHashMap<>();
            InstructionIterator nestedVectorScan =
                currentProgram.getListing().getInstructions(true);
            while (nestedVectorScan.hasNext()) {
                monitor.checkCancelled();
                Instruction ins = nestedVectorScan.next();
                Function containing = currentProgram.getFunctionManager()
                    .getFunctionContaining(ins.getAddress());
                if (containing == null) continue;
                for (String rawOperand : ins.toString().split(",")) {
                    String operand = rawOperand.toLowerCase();
                    if (!operand.contains("[") ||
                        operand.contains("[rsp") || operand.contains("[rbp")) continue;
                    for (String offset : nestedVectorOffsets) {
                        String hex = offset.substring(1);
                        if (operand.matches(".*\\+\\s*" + hex + "(?![0-9a-f]).*")) {
                            nestedVectorOwners.put(containing.getEntryPoint(), containing);
                            break;
                        }
                    }
                }
            }
            int nestedVectorAccessCount = 0;
            for (Function owner : nestedVectorOwners.values()) {
                InstructionIterator ownerInstructions =
                    currentProgram.getListing().getInstructions(owner.getBody(), true);
                while (ownerInstructions.hasNext()) {
                    monitor.checkCancelled();
                    Instruction ins = ownerInstructions.next();
                    String assembly = ins.toString();
                    String lowerAssembly = assembly.toLowerCase();
                    int firstSpace = lowerAssembly.indexOf(' ');
                    String mnemonic = firstSpace >= 0
                        ? lowerAssembly.substring(0, firstSpace)
                        : lowerAssembly;
                    String[] operands = assembly.split(",");
                    for (int operandIndex = 0; operandIndex < operands.length; operandIndex++) {
                        String operand = operands[operandIndex].toLowerCase();
                        if (!operand.contains("[") ||
                            operand.contains("[rsp") || operand.contains("[rbp")) continue;
                        String displacement = null;
                        for (String offset : nestedVectorOffsets) {
                            String hex = offset.substring(1);
                            if (operand.matches(".*\\+\\s*" + hex + "(?![0-9a-f]).*")) {
                                displacement = offset;
                                break;
                            }
                        }
                        if (displacement == null) continue;
                        String access;
                        if ("lea".equals(mnemonic)) {
                            access = "ADDRESS";
                        } else if (operandIndex > 0 ||
                            mnemonic.startsWith("cmp") || mnemonic.startsWith("test") ||
                            mnemonic.startsWith("bt")) {
                            access = "READ";
                        } else if (mnemonic.startsWith("mov") || mnemonic.startsWith("stos") ||
                            mnemonic.startsWith("xchg")) {
                            access = "WRITE";
                        } else {
                            access = "READ/WRITE?";
                        }
                        nestedVectorAccessCount++;
                        if (nestedVectorAccessCount <= 3000) {
                            out.printf("| %s | %s | %s | %s | %s | %s | %s |%n",
                                ins.getAddress(), owner.getName(), owner.getEntryPoint(),
                                access, displacement, operands[operandIndex].replace("|", "\\|"),
                                assembly.replace("|", "\\|"));
                        }
                    }
                }
            }
            out.println();
            out.println("- Functions with a nested vector-slot access: " + nestedVectorOwners.size());
            out.println("- Nested vector-slot candidate accesses: " + nestedVectorAccessCount);
            if (nestedVectorAccessCount > 3000) {
                out.println("- Only the first 3000 candidate accesses are listed.");
            }
            out.println();

            out.println("## Render-context and sequence-to-frame owner callsite windows");
            out.println();
            out.println("The following callers surround the native render-context entry and S5API forward path. These instruction windows preserve Win64 register/stack argument setup and buffer-pointer arithmetic so the phone-sequence position grid can be distinguished from the 513-bin spectral grid.");
            out.println();

            String[][] renderOwnerTargets = {
                {"1800aec40", "render-context forward orchestration"},
                {"1800aeea0", "public render request wrapper"},
                {"1800aed70", "alternate public render request wrapper"},
                {"1800aef40", "render request helper A"},
                {"1800aeb10", "render request helper B"},
                {"1800c1a30", "model forward transition wrapper"},
                {"1800ccdb0", "render-context / model-state transition owner"},
                {"1800c7ad0", "S5API per-frame render-state forward path"}
            };
            String[] renderOwnerNames = {
                "1800aec40", "1800aeea0", "1800aed70", "1800aef40",
                "1800aeb10", "1800c1a30", "1800ccdb0", "1800c7ad0"
            };

            for (int ownerIndex = 0; ownerIndex < renderOwnerNames.length; ownerIndex++) {
                Address ownerAddress = toAddr(renderOwnerNames[ownerIndex]);
                Function owner = currentProgram.getFunctionManager()
                    .getFunctionAt(ownerAddress);
                if (owner == null) continue;
                out.println("### Owner " + owner.getName() + " at " + ownerAddress);
                out.println();
                for (String[] target : renderOwnerTargets) {
                    Address targetAddress = toAddr(target[0]);
                    out.println("#### " + targetAddress + " — " + target[1]);
                    out.println();
                    InstructionIterator instructions =
                        currentProgram.getListing().getInstructions(owner.getBody(), true);
                    ArrayDeque<Instruction> preceding = new ArrayDeque<>();
                    int matches = 0;
                    while (instructions.hasNext()) {
                        monitor.checkCancelled();
                        Instruction ins = instructions.next();
                        boolean match = false;
                        for (Reference ref : ins.getReferencesFrom()) {
                            if (ref.getReferenceType().isCall() &&
                                ref.getToAddress().equals(targetAddress)) {
                                match = true;
                                break;
                            }
                        }
                        if (match) {
                            matches++;
                            out.println("Callsite: " + ins.getAddress());
                            out.println("~~~asm");
                            for (Instruction prior : preceding) {
                                out.println(prior.getAddress() + "  " + prior.toString());
                            }
                            out.println(ins.getAddress() + "  " + ins.toString());
                            out.println("~~~");
                            out.println();
                        }
                        preceding.addLast(ins);
                        while (preceding.size() > 112) preceding.removeFirst();
                    }
                    if (matches == 0) out.println("- No direct call recovered in this owner.");
                    out.println();
                }
            }

            out.println("## Active multipart output-head and carrier callsite argument windows");
            out.println();
            out.println("These instruction windows retain the Win64 register/stack setup and pointer arithmetic before the output-head and excitation/provider-copy calls. They recover per-part feature pointers, modulation-table strides, carrier Dense inputs, generated excitation, and the destinations of the two provider float vectors.");
            out.println();

            String[][] outputHeadTargets = {
                {"1800d52b0", "AVX2 complex modulation accumulator"},
                {"1800d5610", "general complex modulation accumulator"},
                {"1800cea30", "carrier affine vector path A"},
                {"1800ceba0", "carrier affine vector path B"},
                {"1800c3740", "active carrier Dense/GEMM projection"},
                {"1800c7920", "global feature normalization"},
                {"1800c5260", "fallback Dense projection"},
                {"1800c3930", "multipart rotation/gating coefficient dispatcher"},
                {"1800c4080", "per-part interpolation helper A"},
                {"1800c39f0", "per-part interpolation helper B"},
                {"1800aec40", "render-context forward orchestration"},
                {"1800aeea0", "public render request wrapper"},
                {"1800aed70", "alternate public render request wrapper"},
                {"1800c1a30", "model forward transition wrapper"},
                {"1800ccdb0", "render-context / model-state transition owner"},
                {"18012b140", "carrier-generator wrapper"},
                {"18012b320", "alternate carrier-generator wrapper"},
                {"18012b4a0", "carrier frame generator core"},
                {"18012b620", "per-state carrier transform kernel"},
                {"18012bb30", "batched/vectorized carrier transform kernel"},
                {"18012b330", "carrier transform-state dispatch loop"}
            };
            Function[] outputHeadOwners = {
                modulationCaller,
                currentProgram.getFunctionManager().getFunctionAt(toAddr("1800c3930"))
            };
            String[] outputHeadOwnerNames = {
                "FUN_1800c7ad0",
                "FUN_1800c3930"
            };

            for (int ownerIndex = 0; ownerIndex < outputHeadOwners.length; ownerIndex++) {
                Function owner = outputHeadOwners[ownerIndex];
                if (owner == null) continue;
                out.println("### Callsite owner: " + outputHeadOwnerNames[ownerIndex] +
                    " at " + owner.getEntryPoint());
                out.println();

                for (String[] target : outputHeadTargets) {
                    Address targetAddress = toAddr(target[0]);
                    out.println("#### " + targetAddress + " — " + target[1]);
                    out.println();

                    InstructionIterator instructions =
                        currentProgram.getListing().getInstructions(owner.getBody(), true);
                    ArrayDeque<Instruction> preceding = new ArrayDeque<>();
                    int matchingCalls = 0;
                    while (instructions.hasNext()) {
                        monitor.checkCancelled();
                        Instruction ins = instructions.next();
                        boolean match = false;
                        for (Reference ref : ins.getReferencesFrom()) {
                            if (ref.getReferenceType().isCall() &&
                                ref.getToAddress().equals(targetAddress)) {
                                match = true;
                                break;
                            }
                        }
                        if (match) {
                            matchingCalls++;
                            out.println("Callsite: " + ins.getAddress());
                            out.println("~~~asm");
                            for (Instruction prior : preceding) {
                                out.println(prior.getAddress() + "  " + prior.toString());
                            }
                            out.println(ins.getAddress() + "  " + ins.toString());
                            out.println("~~~");
                            out.println();
                        }
                        preceding.addLast(ins);
                        while (preceding.size() > 88) preceding.removeFirst();
                    }
                    if (matchingCalls == 0) out.println("- No direct call recovered in this owner.");
                    out.println();
                }
            }

            out.println("## Multipart interpolation helper instruction windows");
            out.println();
            out.println("Every direct and indirect CALL instruction in the three interpolation helpers is recorded with its surrounding setup. This preserves register/stack arguments and indirect SIMD-dispatch calls that do not create a direct function reference.");
            out.println();

            String[] interpolationOwnerAddresses = {
                "1800c3930", "1800c4080", "1800c39f0"
            };
            String[] interpolationOwnerLabels = {
                "FUN_1800c3930 — multipart interpolation dispatcher",
                "FUN_1800c4080 — per-part interpolation helper A",
                "FUN_1800c39f0 — per-part interpolation helper B"
            };

            for (int ownerIndex = 0; ownerIndex < interpolationOwnerAddresses.length; ownerIndex++) {
                Address ownerAddress = toAddr(interpolationOwnerAddresses[ownerIndex]);
                Function owner = currentProgram.getFunctionManager().getFunctionAt(ownerAddress);
                out.println("### " + interpolationOwnerLabels[ownerIndex]);
                out.println();
                if (owner == null) {
                    out.println("- Function was not recovered at " + ownerAddress + ".");
                    out.println();
                    continue;
                }

                ArrayList<Instruction> ownerInstructions = new ArrayList<>();
                InstructionIterator iterator =
                    currentProgram.getListing().getInstructions(owner.getBody(), true);
                while (iterator.hasNext()) {
                    monitor.checkCancelled();
                    ownerInstructions.add(iterator.next());
                }

                int callNumber = 0;
                for (int instructionIndex = 0;
                     instructionIndex < ownerInstructions.size();
                     instructionIndex++) {
                    monitor.checkCancelled();
                    Instruction instruction = ownerInstructions.get(instructionIndex);
                    if (!"CALL".equalsIgnoreCase(instruction.getMnemonicString())) {
                        continue;
                    }

                    callNumber++;
                    out.println("#### Call " + callNumber + " at " + instruction.getAddress());
                    out.println();
                    out.println("| Address | Instruction |");
                    out.println("|---:|---|");
                    int begin = Math.max(0, instructionIndex - 40);
                    int end = Math.min(ownerInstructions.size(), instructionIndex + 7);
                    for (int contextIndex = begin; contextIndex < end; contextIndex++) {
                        Instruction contextInstruction = ownerInstructions.get(contextIndex);
                        out.printf("| %s | `%s` |%n",
                            contextInstruction.getAddress(), contextInstruction.toString());
                    }
                    out.println();
                }

                if (callNumber == 0) {
                    out.println("- No CALL instructions were recovered in this helper.");
                    out.println();
                }
            }

            out.println("## VSM frame-stack and pre-projection callsite windows");
            out.println();
            out.println("These callsite windows trace the generic VSM frame stack independently from the Megpoid VTB2 multipart spectral head. FUN_18003e920 is the direct wrapper around two pre-projections and the FUN_180076080/FUN_180077520 pair; Func_417eec3e owns the outer call context.");
            out.println();

            String[][] frameStackTargets = {
                {"18007a0a0", "pre-frame vector projection operator"},
                {"180076080", "stateful frame-history and operator preparation"},
                {"180077520", "branch-indexed frame vector projection stack"},
                {"18003e920", "pre-projection/residual wrapper"},
                {"18003ab70", "timed-phone event feature preparation"},
                {"180056d60", "phone-feature/render context descriptor initializer"},
                {"180057880", "pre-projection context initializer"},
                {"18005df50", "frame matrix weight loader"},
                {"180065510", "frame matrix bias loader"},
                {"180060270", "nested frame-model object initializer"},
                {"180064670", "typed VTMG tensor to BlockMatrix loader"},
                {"180068190", "nine-layer VTMG model-object loader"}
            };
            Function[] frameStackOwners = {
                currentProgram.getFunctionManager().getFunctionAt(toAddr("18003e920")),
                currentProgram.getFunctionManager().getFunctionAt(toAddr("180085d10")),
                currentProgram.getFunctionManager().getFunctionAt(toAddr("180084040")),
                currentProgram.getFunctionManager().getFunctionAt(toAddr("18008e350")),
                currentProgram.getFunctionManager().getFunctionAt(toAddr("1800873a0")),
                currentProgram.getFunctionManager().getFunctionAt(toAddr("180060270")),
                currentProgram.getFunctionManager().getFunctionAt(toAddr("1800591d0")),
                currentProgram.getFunctionManager().getFunctionAt(toAddr("18005a980")),
                currentProgram.getFunctionManager().getFunctionAt(toAddr("180068190"))
            };
            String[] frameStackOwnerNames = {
                "FUN_18003e920",
                "Func_417eec3e",
                "Func_133d38ab",
                "Func_5fd62874",
                "Func_47a12a73",
                "FUN_180060270",
                "FUN_1800591d0",
                "FUN_18005a980",
                "FUN_180068190"
            };

            for (int ownerIndex = 0; ownerIndex < frameStackOwners.length; ownerIndex++) {
                Function owner = frameStackOwners[ownerIndex];
                if (owner == null) continue;
                out.println("### Callsite owner: " + frameStackOwnerNames[ownerIndex] +
                    " at " + owner.getEntryPoint());
                out.println();
                for (String[] target : frameStackTargets) {
                    Address targetAddress = toAddr(target[0]);
                    out.println("#### " + targetAddress + " — " + target[1]);
                    out.println();
                    InstructionIterator instructions =
                        currentProgram.getListing().getInstructions(owner.getBody(), true);
                    ArrayDeque<Instruction> preceding = new ArrayDeque<>();
                    int matchingCalls = 0;
                    while (instructions.hasNext()) {
                        monitor.checkCancelled();
                        Instruction ins = instructions.next();
                        boolean match = false;
                        for (Reference ref : ins.getReferencesFrom()) {
                            if (ref.getReferenceType().isCall() &&
                                ref.getToAddress().equals(targetAddress)) {
                                match = true;
                                break;
                            }
                        }
                        if (match) {
                            matchingCalls++;
                            out.println("Callsite: " + ins.getAddress());
                            out.println("~~~asm");
                            for (Instruction prior : preceding) {
                                out.println(prior.getAddress() + "  " + prior.toString());
                            }
                            out.println(ins.getAddress() + "  " + ins.toString());
                            out.println("~~~");
                            out.println();
                        }
                        preceding.addLast(ins);
                        while (preceding.size() > 120) preceding.removeFirst();
                    }
                    if (matchingCalls == 0) out.println("- No direct call recovered in this owner.");
                    out.println();
                }
            }

            out.println("## VSM frame-stack direct caller references");
            out.println();
            out.println("| Target | Target function | Caller | Call site |");
            out.println("|---:|---|---|---:|");
            String[] frameTargets = {
                "18003ab70", "18006c720", "180057880", "18005df50",
                "180065510", "180060270", "180068190", "180064670",
                "18007a0a0", "180076080", "180077520"
            };
            int frameCallerCount = 0;
            for (String targetHex : frameTargets) {
                Address targetAddress = toAddr(targetHex);
                Function targetFunction =
                    currentProgram.getFunctionManager().getFunctionAt(targetAddress);
                if (targetFunction == null) {
                    targetFunction = currentProgram.getFunctionManager().getFunctionContaining(targetAddress);
                }
                ReferenceIterator refs =
                    currentProgram.getReferenceManager().getReferencesTo(targetAddress);
                while (refs.hasNext()) {
                    Reference ref = refs.next();
                    if (!ref.getReferenceType().isCall()) continue;
                    Function caller =
                        currentProgram.getFunctionManager().getFunctionContaining(ref.getFromAddress());
                    if (caller == null) continue;
                    frameCallerCount++;
                    out.printf("| %s | %s | %s at %s | %s |%n",
                        targetAddress,
                        targetFunction == null ? "not recovered" : targetFunction.getName(),
                        caller.getName(), caller.getEntryPoint(), ref.getFromAddress());
                }
            }
            if (frameCallerCount == 0) {
                out.println("| - | - | no direct caller references recovered | - |");
            }
            out.println();

            out.println("## Frame-window generator callers");
            out.println();
            Address frameWindowTarget = toAddr("18012a9a0");
            ReferenceIterator frameWindowRefs =
                currentProgram.getReferenceManager().getReferencesTo(frameWindowTarget);
            int frameWindowCallerCount = 0;
            while (frameWindowRefs.hasNext()) {
                Reference ref = frameWindowRefs.next();
                if (!ref.getReferenceType().isCall()) continue;
                Function caller = currentProgram.getFunctionManager()
                    .getFunctionContaining(ref.getFromAddress());
                if (caller == null) continue;
                frameWindowCallerCount++;
                out.printf("- %s at %s, call site %s%n",
                    caller.getName(), caller.getEntryPoint(), ref.getFromAddress());
            }
            if (frameWindowCallerCount == 0) {
                out.println("- No direct call reference recovered.");
            }
            out.println();

            out.println("## Native callsite instructions for transform-state factories");
            out.println();
            Function descriptorOwner =
                currentProgram.getFunctionManager().getFunctionAt(toAddr("1800d5a00"));
            if (descriptorOwner == null) {
                out.println("- FUN_1800d5a00 was not recovered.");
            } else {
                String[] factoryTargets = {"1800b8d20", "1800b8e00"};
                for (String targetHex : factoryTargets) {
                    Address targetAddress = toAddr(targetHex);
                    out.println("### Call to " + targetAddress);
                    out.println();
                    InstructionIterator ownerInstructions =
                        currentProgram.getListing().getInstructions(descriptorOwner.getBody(), true);
                    ArrayDeque<Instruction> preceding = new ArrayDeque<>();
                    int matchingCalls = 0;
                    while (ownerInstructions.hasNext()) {
                        monitor.checkCancelled();
                        Instruction ins = ownerInstructions.next();
                        boolean match = false;
                        for (Reference ref : ins.getReferencesFrom()) {
                            if (ref.getReferenceType().isCall() &&
                                ref.getToAddress().equals(targetAddress)) {
                                match = true;
                                break;
                            }
                        }
                        if (match) {
                            matchingCalls++;
                            out.println("Callsite: " + ins.getAddress());
                            out.println("~~~asm");
                            for (Instruction prior : preceding) {
                                out.println(prior.getAddress() + "  " + prior.toString());
                            }
                            out.println(ins.getAddress() + "  " + ins.toString());
                            out.println("~~~");
                            out.println();
                        }
                        preceding.addLast(ins);
                        while (preceding.size() > 48) preceding.removeFirst();
                    }
                    if (matchingCalls == 0) {
                        out.println("- No direct call instruction found in FUN_1800d5a00.");
                    }
                    out.println();
                }
            }

            out.println("## Render-root scalar population callsite");
            out.println();
            Function rootBuilder =
                currentProgram.getFunctionManager().getFunctionAt(toAddr("1800ced10"));
            if (rootBuilder == null) {
                out.println("- FUN_1800ced10 was not recovered.");
            } else {
                Address targetAddress = toAddr("1800d5a00");
                InstructionIterator rootInstructions =
                    currentProgram.getListing().getInstructions(rootBuilder.getBody(), true);
                ArrayDeque<Instruction> preceding = new ArrayDeque<>();
                int matchingCalls = 0;
                while (rootInstructions.hasNext()) {
                    monitor.checkCancelled();
                    Instruction ins = rootInstructions.next();
                    boolean match = false;
                    for (Reference ref : ins.getReferencesFrom()) {
                        if (ref.getReferenceType().isCall() &&
                            ref.getToAddress().equals(targetAddress)) {
                            match = true;
                            break;
                        }
                    }
                    if (match) {
                        matchingCalls++;
                        out.println("Callsite: " + ins.getAddress());
                        out.println("~~~asm");
                        for (Instruction prior : preceding) {
                            out.println(prior.getAddress() + "  " + prior.toString());
                        }
                        out.println(ins.getAddress() + "  " + ins.toString());
                        out.println("~~~");
                        out.println();
                    }
                    preceding.addLast(ins);
                    while (preceding.size() > 64) preceding.removeFirst();
                }
                if (matchingCalls == 0) {
                    out.println("- No direct call to FUN_1800d5a00 found in FUN_1800ced10.");
                }
            }
            out.println();

            out.println("## Output overlap descriptor construction callsites");
            out.println();
            out.println("| Target address | Function | Direct caller | Call site |");
            out.println("|---:|---|---|---:|");
            String[] outputDescriptorTargets = {
                "1800d5a00", "1800b8d20", "180127d00", "180127dc0",
                "1800ad9d0", "1800ada20"
            };
            int outputDescriptorReferenceCount = 0;
            for (String hex : outputDescriptorTargets) {
                Address targetAddress = toAddr(hex);
                Function targetFunction =
                    currentProgram.getFunctionManager().getFunctionAt(targetAddress);
                if (targetFunction == null) {
                    targetFunction = currentProgram.getFunctionManager()
                        .getFunctionContaining(targetAddress);
                }
                ReferenceIterator targetRefs =
                    currentProgram.getReferenceManager().getReferencesTo(targetAddress);
                while (targetRefs.hasNext()) {
                    Reference ref = targetRefs.next();
                    if (!ref.getReferenceType().isCall()) continue;
                    Function caller = currentProgram.getFunctionManager()
                        .getFunctionContaining(ref.getFromAddress());
                    if (caller == null) continue;
                    outputDescriptorReferenceCount++;
                    out.printf("| %s | %s | %s at %s | %s |%n",
                        targetAddress,
                        targetFunction == null ? "not recovered" : targetFunction.getName(),
                        caller.getName(), caller.getEntryPoint(), ref.getFromAddress());
                }
            }
            if (outputDescriptorReferenceCount == 0) {
                out.println("| - | - | no direct callers recovered | - |");
            }
            out.println();

            out.println("## Direct callers of model/context target");
            out.println();
            Address modelTarget = toAddr("1801361f0");
            ReferenceIterator refs = currentProgram.getReferenceManager().getReferencesTo(modelTarget);
            int callerCount = 0;
            while (refs.hasNext()) {
                Reference ref = refs.next();
                Function caller = currentProgram.getFunctionManager().getFunctionContaining(ref.getFromAddress());
                if (caller != null) {
                    callerCount++;
                    out.printf("- %s at %s, call site %s%n",
                        caller.getName(), caller.getEntryPoint(), ref.getFromAddress());
                }
            }
            if (callerCount == 0) out.println("- No direct references recovered at the exact entry address.");
            out.println();

            out.println("## Direct callers of note/event feature builder");
            out.println();
            Address inputTarget = toAddr("18006c720");
            ReferenceIterator inputRefs = currentProgram.getReferenceManager().getReferencesTo(inputTarget);
            int inputCallerCount = 0;
            while (inputRefs.hasNext()) {
                Reference ref = inputRefs.next();
                Function caller = currentProgram.getFunctionManager().getFunctionContaining(ref.getFromAddress());
                if (caller != null) {
                    inputCallerCount++;
                    out.printf("- %s at %s, call site %s%n",
                        caller.getName(), caller.getEntryPoint(), ref.getFromAddress());
                }
            }
            if (inputCallerCount == 0) out.println("- No direct references recovered at the exact entry address.");
            out.println();

            out.println("## Direct callers of phone-event adapter");
            out.println();
            Address phoneAdapterTarget = toAddr("18003ab70");
            ReferenceIterator phoneAdapterRefs =
                currentProgram.getReferenceManager().getReferencesTo(phoneAdapterTarget);
            int phoneAdapterCallerCount = 0;
            while (phoneAdapterRefs.hasNext()) {
                Reference ref = phoneAdapterRefs.next();
                Function caller = currentProgram.getFunctionManager()
                    .getFunctionContaining(ref.getFromAddress());
                if (caller == null) continue;
                phoneAdapterCallerCount++;
                out.printf("- %s at %s, call site %s%n",
                    caller.getName(), caller.getEntryPoint(), ref.getFromAddress());
            }
            if (phoneAdapterCallerCount == 0) {
                out.println("- No direct references recovered at the exact entry address.");
            }
            out.println();

            out.println("## Direct callers of phone-category context initializer");
            out.println();
            Address phoneMapTarget = toAddr("180050aa0");
            ReferenceIterator phoneMapRefs =
                currentProgram.getReferenceManager().getReferencesTo(phoneMapTarget);
            int phoneMapCallerCount = 0;
            while (phoneMapRefs.hasNext()) {
                Reference ref = phoneMapRefs.next();
                Function caller = currentProgram.getFunctionManager()
                    .getFunctionContaining(ref.getFromAddress());
                if (caller == null) continue;
                phoneMapCallerCount++;
                out.printf("- %s at %s, call site %s%n",
                    caller.getName(), caller.getEntryPoint(), ref.getFromAddress());
            }
            if (phoneMapCallerCount == 0) {
                out.println("- No direct references recovered at the exact entry address.");
            }
            out.println();

            out.println("## Direct callers of global phone-vocabulary constructor");
            out.println();
            Address vocabularyConstructor = toAddr("180003a90");
            ReferenceIterator constructorRefs =
                currentProgram.getReferenceManager().getReferencesTo(vocabularyConstructor);
            int constructorCallerCount = 0;
            while (constructorRefs.hasNext()) {
                Reference ref = constructorRefs.next();
                Function caller = currentProgram.getFunctionManager()
                    .getFunctionContaining(ref.getFromAddress());
                if (caller == null) continue;
                constructorCallerCount++;
                out.printf("- %s at %s, call site %s%n",
                    caller.getName(), caller.getEntryPoint(), ref.getFromAddress());
            }
            if (constructorCallerCount == 0) {
                out.println("- No direct caller recovered; constructor may be registered through CRT initialization metadata.");
            }
            out.println();

            out.println("## Direct callers of phone-label category map builder");
            out.println();
            Address categoryMapBuilder = toAddr("18006c520");
            ReferenceIterator categoryMapBuilderRefs =
                currentProgram.getReferenceManager().getReferencesTo(categoryMapBuilder);
            int categoryMapCallerCount = 0;
            while (categoryMapBuilderRefs.hasNext()) {
                Reference ref = categoryMapBuilderRefs.next();
                Function caller = currentProgram.getFunctionManager()
                    .getFunctionContaining(ref.getFromAddress());
                if (caller == null) continue;
                categoryMapCallerCount++;
                out.printf("- %s at %s, call site %s%n",
                    caller.getName(), caller.getEntryPoint(), ref.getFromAddress());
            }
            if (categoryMapCallerCount == 0) {
                out.println("- No direct call reference recovered; inspect vtable/initializer paths.");
            }
            out.println();

            // Trace the active render-context constructor that calls the
            // phone-category tree builder. The descriptor at context +0xD0
            // is consumed by FUN_18006c720, but the setter path for its
            // category-width, duration and context-count fields has not yet
            // been assigned. Include the owner initializer and its direct
            // callers as explicit seeds rather than relying on call-closure
            // reachability from the generic frame entry points.
            out.println("## Phone-feature descriptor context construction");
            out.println();
            out.println("| Target | Target function | Direct caller | Call site |");
            out.println("|---:|---|---|---:|");
            String[] phoneDescriptorTargets = {"1800591d0", "180050aa0"};
            int phoneDescriptorTargetCount = 0;
            for (String targetHex : phoneDescriptorTargets) {
                Address targetAddress = toAddr(targetHex);
                Function targetFunction = currentProgram.getFunctionManager()
                    .getFunctionAt(targetAddress);
                if (targetFunction == null) {
                    targetFunction = currentProgram.getFunctionManager()
                        .getFunctionContaining(targetAddress);
                }
                if (targetFunction != null) {
                    phoneDescriptorTargetCount++;
                    if (!selected.containsKey(targetFunction.getEntryPoint()) &&
                        selected.size() < MAX_FUNCTIONS) {
                        selected.put(targetFunction.getEntryPoint(), targetFunction);
                        queue.addLast(new Work(targetFunction, 0));
                    }
                    out.printf("| %s | %s at %s | - | - |%n",
                        targetAddress, targetFunction.getName(), targetFunction.getEntryPoint());
                } else {
                    out.printf("| %s | function not recovered | - | - |%n", targetAddress);
                }

                ReferenceIterator ownerRefs = currentProgram.getReferenceManager()
                    .getReferencesTo(targetAddress);
                while (ownerRefs.hasNext()) {
                    monitor.checkCancelled();
                    Reference ref = ownerRefs.next();
                    if (!ref.getReferenceType().isCall()) continue;
                    Function caller = currentProgram.getFunctionManager()
                        .getFunctionContaining(ref.getFromAddress());
                    if (caller == null) continue;
                    phoneDescriptorTargetCount++;
                    if (!selected.containsKey(caller.getEntryPoint()) &&
                        selected.size() < MAX_FUNCTIONS) {
                        selected.put(caller.getEntryPoint(), caller);
                        queue.addLast(new Work(caller, 0));
                    }
                    out.printf("| %s | %s | %s at %s | %s |%n",
                        targetAddress,
                        targetFunction == null ? "not recovered" : targetFunction.getName(),
                        caller.getName(), caller.getEntryPoint(), ref.getFromAddress());
                }
            }
            if (phoneDescriptorTargetCount == 0) {
                out.println("| - | no phone descriptor constructors or direct callers recovered | - | - |");
            }
            out.println();

            out.println("## Grouped phone-vocabulary global references");
            out.println();
            out.println("| Global address | Referencing function | Reference site | Reference type |");
            out.println("|---:|---|---:|---|");
            String[] phoneVocabularyGlobals = {"1801c4160", "1801c4168"};
            int vocabularyReferenceCount = 0;
            for (String hex : phoneVocabularyGlobals) {
                Address globalAddress = toAddr(hex);
                ReferenceIterator vocabularyRefs =
                    currentProgram.getReferenceManager().getReferencesTo(globalAddress);
                while (vocabularyRefs.hasNext()) {
                    Reference ref = vocabularyRefs.next();
                    Function caller = currentProgram.getFunctionManager()
                        .getFunctionContaining(ref.getFromAddress());
                    if (caller == null) continue;
                    vocabularyReferenceCount++;
                    out.printf("| %s | %s at %s | %s | %s |%n",
                        globalAddress, caller.getName(), caller.getEntryPoint(),
                        ref.getFromAddress(), ref.getReferenceType());
                }
                byte[] raw = new byte[0x40];
                try {
                    currentProgram.getMemory().getBytes(globalAddress, raw);
                    StringBuilder hexBytes = new StringBuilder();
                    for (byte b : raw) hexBytes.append(String.format("%02x", b & 0xff));
                    out.printf("- Initial bytes at %s: %s%n", globalAddress, hexBytes);
                } catch (Exception e) {
                    out.printf("- Initial bytes at %s: unavailable (%s)%n",
                        globalAddress, e.getMessage());
                }
            }
            if (vocabularyReferenceCount == 0) {
                out.println("| - | no code references recovered | - | - |");
            }
            out.println();

            out.println("## Direct callers of S5API runtime-context allocator");
            out.println();
            Address allocatorTarget = toAddr("180012b40");
            ReferenceIterator allocatorRefs =
                currentProgram.getReferenceManager().getReferencesTo(allocatorTarget);
            int allocatorCallerCount = 0;
            while (allocatorRefs.hasNext()) {
                Reference ref = allocatorRefs.next();
                Function caller = currentProgram.getFunctionManager()
                    .getFunctionContaining(ref.getFromAddress());
                if (caller == null) continue;
                allocatorCallerCount++;
                out.printf("- %s at %s, call site %s%n",
                    caller.getName(), caller.getEntryPoint(), ref.getFromAddress());
            }
            if (allocatorCallerCount == 0) {
                out.println("- No direct references recovered at the exact entry address.");
            }
            out.println();

            // The phone-label classifier (FUN_180074a50) searches a global
            // string/index tree and two alias-table ranges. Trace references
            // to the tree root and every alias-table pointer slot so the
            // runtime initializer can be recovered rather than guessing IDs
            // from .rdata string order.
            out.println("## Global phoneme-map and alias-table cross-references");
            out.println();
            out.println("| Global address | Referencing function | Reference site | Reference type |");
            out.println("|---:|---|---:|---|");
            String[][] globalRanges = {
                {"1801c3080", "1801c3238"},
                {"1801c3240", "1801c3328"},
                {"1801c4140", "1801c4148"},
                {"1801c4160", "1801c4170"}
            };
            int globalReferenceCount = 0;
            for (String[] range : globalRanges) {
                Address begin = toAddr(range[0]);
                long endOffset = Long.parseLong(range[1], 16) -
                    Long.parseLong(range[0], 16);
                for (long offset = 0; offset < endOffset; offset += 8) {
                    monitor.checkCancelled();
                    Address globalAddress = begin.add(offset);
                    ReferenceIterator globalRefs =
                        currentProgram.getReferenceManager().getReferencesTo(globalAddress);
                    while (globalRefs.hasNext()) {
                        Reference ref = globalRefs.next();
                        Function caller = currentProgram.getFunctionManager()
                            .getFunctionContaining(ref.getFromAddress());
                        if (caller == null) continue;
                        globalReferenceCount++;
                        out.printf("| %s | %s at %s | %s | %s |%n",
                            globalAddress, caller.getName(), caller.getEntryPoint(),
                            ref.getFromAddress(), ref.getReferenceType());
                        if (!selected.containsKey(caller.getEntryPoint()) &&
                            selected.size() < MAX_FUNCTIONS) {
                            selected.put(caller.getEntryPoint(), caller);
                            queue.addLast(new Work(caller, 0));
                        }
                    }
                }
            }
            if (globalReferenceCount == 0) {
                out.println("| - | no code references recovered | - | - |");
            }
            out.println();

            // Retain the owners above the discovered frame wrappers. This
            // follows the call chain upward without assuming that any wrapper
            // itself constructs the 0x38-byte stage records.
            String[] frameWrapperTargets = {
                "18002dc20", "18002ced0", "18002b780", "18002ad50",
                "18002b080", "180030730", "18005a980", "18005b9a0",
                // The actual frame-state constructor and the workspace allocator.
                "180060270", "18005cba0",
                // Frame-stage property/object constructors called from the frame-state builder.
                "18001e360", "18005e120", "1800656e0",
                // Feature width, model-state scalar setup, and property conversion helpers.
                "18004d660", "18004f2d0", "180047990", "180047820"
            };
            out.println("## Direct callers of VSM frame-state construction helpers");
            out.println();
            out.println("| Target | Direct caller | Call site |");
            out.println("|---:|---|---:|");
            String[] frameConstructionTargets = {
                "180060270", "18005cba0", "18001e360",
                "18005e120", "1800656e0", "18004d660"
            };
            for (String targetHex : frameConstructionTargets) {
                Address targetAddress = toAddr(targetHex);
                ReferenceIterator constructionRefs = currentProgram.getReferenceManager()
                    .getReferencesTo(targetAddress);
                while (constructionRefs.hasNext()) {
                    monitor.checkCancelled();
                    Reference ref = constructionRefs.next();
                    if (!ref.getReferenceType().isCall()) continue;
                    Function caller = currentProgram.getFunctionManager()
                        .getFunctionContaining(ref.getFromAddress());
                    if (caller == null) continue;
                    out.printf("| %s | %s at %s | %s |%n",
                        targetAddress, caller.getName(), caller.getEntryPoint(),
                        ref.getFromAddress());
                    if (!selected.containsKey(caller.getEntryPoint()) &&
                        selected.size() < MAX_FUNCTIONS) {
                        selected.put(caller.getEntryPoint(), caller);
                        queue.addLast(new Work(caller, 0));
                    }
                }
            }
            out.println();

            out.println("## Direct callers above the frame-wrapper layer");
            out.println();
            out.println("| Target | Direct caller | Call site |");
            out.println("|---:|---|---:|");
            for (String targetHex : frameWrapperTargets) {
                Address targetAddress = toAddr(targetHex);
                ReferenceIterator wrapperRefs = currentProgram.getReferenceManager()
                    .getReferencesTo(targetAddress);
                while (wrapperRefs.hasNext()) {
                    monitor.checkCancelled();
                    Reference ref = wrapperRefs.next();
                    if (!ref.getReferenceType().isCall()) continue;
                    Function caller = currentProgram.getFunctionManager()
                        .getFunctionContaining(ref.getFromAddress());
                    if (caller == null) continue;
                    out.printf("| %s | %s at %s | %s |%n",
                        targetAddress, caller.getName(), caller.getEntryPoint(),
                        ref.getFromAddress());
                    if (!selected.containsKey(caller.getEntryPoint()) &&
                        selected.size() < MAX_FUNCTIONS) {
                        selected.put(caller.getEntryPoint(), caller);
                        queue.addLast(new Work(caller, 0));
                    }
                }
            }
            // Include the wrapper helper itself as a direct decompilation seed
            // even when it is not found in the bounded forward closure.
            Function wrapper = currentProgram.getFunctionManager()
                .getFunctionAt(toAddr("18002dc20"));
            if (wrapper != null && !selected.containsKey(wrapper.getEntryPoint()) &&
                selected.size() < MAX_FUNCTIONS) {
                selected.put(wrapper.getEntryPoint(), wrapper);
                queue.addLast(new Work(wrapper, 0));
            }
            out.println();

            // FUN_18003be50 is a fast-exponential approximation. Its
            // callsites are especially important inside the stage activation:
            // one call has no explicit decompiler argument, and the XMM0 value
            // at that call determines the scale multiplied into tanh output.
            out.println("## Fast-exp activation callsite register windows");
            out.println();
            out.println("The instruction window around each call records the XMM0 setup so");
            out.println("the no-explicit-argument invocation is not guessed as exp(0).");
            out.println();
            Address expTarget = toAddr("18003be50");
            ReferenceIterator expRefs = currentProgram.getReferenceManager()
                .getReferencesTo(expTarget);
            int expCallCount = 0;
            while (expRefs.hasNext()) {
                monitor.checkCancelled();
                Reference ref = expRefs.next();
                if (!ref.getReferenceType().isCall()) continue;
                Function caller = currentProgram.getFunctionManager()
                    .getFunctionContaining(ref.getFromAddress());
                if (caller == null) continue;
                InstructionIterator instructions = currentProgram.getListing()
                    .getInstructions(caller.getBody(), true);
                ArrayList<Instruction> body = new ArrayList<>();
                int callIndex = -1;
                while (instructions.hasNext()) {
                    Instruction instruction = instructions.next();
                    body.add(instruction);
                    if (instruction.getAddress().equals(ref.getFromAddress())) {
                        callIndex = body.size() - 1;
                    }
                }
                if (callIndex < 0) continue;
                expCallCount++;
                out.println("### " + caller.getName() + " at " + caller.getEntryPoint() +
                    ", call " + ref.getFromAddress());
                out.println();
                out.println("| Address | Instruction |");
                out.println("|---:|---|");
                int begin = Math.max(0, callIndex - 12);
                int end = Math.min(body.size(), callIndex + 4);
                for (int i = begin; i < end; i++) {
                    Instruction instruction = body.get(i);
                    out.printf("| %s | `%s` |%n",
                        instruction.getAddress(), instruction.toString());
                }
                out.println();
            }
            if (expCallCount == 0) {
                out.println("- No direct calls to FUN_18003be50 were recovered.");
                out.println();
            }

            while (!queue.isEmpty() && selected.size() < MAX_FUNCTIONS) {
                monitor.checkCancelled();
                Work work = queue.removeFirst();
                if (work.depth >= MAX_DEPTH) continue;
                InstructionIterator it = currentProgram.getListing().getInstructions(work.function.getBody(), true);
                while (it.hasNext() && selected.size() < MAX_FUNCTIONS) {
                    Instruction ins = it.next();
                    for (Reference ref : ins.getReferencesFrom()) {
                        if (!ref.getReferenceType().isCall()) continue;
                        Function callee = currentProgram.getFunctionManager().getFunctionAt(ref.getToAddress());
                        if (callee == null) callee = currentProgram.getFunctionManager().getFunctionContaining(ref.getToAddress());
                        if (callee != null && !selected.containsKey(callee.getEntryPoint())) {
                            selected.put(callee.getEntryPoint(), callee);
                            queue.addLast(new Work(callee, work.depth + 1));
                        }
                    }
                }
            }

            out.println("## Decompilation");
            out.println();
            out.println("- Selected functions: " + selected.size());
            out.println("- Maximum call depth: " + MAX_DEPTH);
            out.println();
            DecompInterface decompiler = new DecompInterface();
            decompiler.setOptions(new DecompileOptions());
            decompiler.openProgram(currentProgram);
            try {
                int index = 0;
                for (Map.Entry<Address, Function> entry : selected.entrySet()) {
                    monitor.checkCancelled();
                    Function f = entry.getValue();
                    index++;
                    out.println("### " + index + ". " + f.getName() + " at " + f.getEntryPoint());
                    out.println();
                    out.println("- Prototype: " + f.getReturnType().getDisplayName() + " " + f.getName() + "(" + parameters(f) + ")");
                    out.println("- Body bytes: " + f.getBody().getNumAddresses());
                    DecompileResults result = decompiler.decompileFunction(f, 25, monitor);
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
        println("S5API renderer deep report written: " + output.getAbsolutePath());
    }

    /**
     * Excludes direct RSP/RBP-relative stack locals from object-field scans.
     * This is intentionally conservative: register aliases derived from the
     * stack pointer are not classified here and remain unfiltered candidates.
     */
    private boolean isStackFrameDisplacement(
        Function function,
        Instruction instruction,
        long displacement
    ) {
        for (int operand = 0; operand < instruction.getNumOperands(); operand++) {
            Object[] objects = instruction.getOpObjects(operand);
            for (Object object : objects) {
                if (!(object instanceof ghidra.program.model.lang.Register)) continue;
                String registerName =
                    ((ghidra.program.model.lang.Register)object).getName().toUpperCase();
                if ("RSP".equals(registerName) || "RBP".equals(registerName) ||
                    "ESP".equals(registerName) || "EBP".equals(registerName)) {
                    return true;
                }
            }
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
