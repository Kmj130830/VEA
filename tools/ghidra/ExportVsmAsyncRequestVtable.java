// Focused static trace for the async partial-render request object created by
// FUN_1800780D0. This inspects RTTI, vftable slots, constructor references,
// and candidate links to the VSM worker functions. No target code is executed.
import ghidra.app.decompiler.DecompInterface;
import ghidra.app.decompiler.DecompileOptions;
import ghidra.app.decompiler.DecompileResults;
import ghidra.app.script.GhidraScript;
import ghidra.program.model.address.Address;
import ghidra.program.model.listing.Function;
import ghidra.program.model.listing.Instruction;
import ghidra.program.model.listing.InstructionIterator;
import ghidra.program.model.mem.Memory;
import ghidra.program.model.mem.MemoryBlock;
import ghidra.program.model.symbol.Reference;
import ghidra.program.model.symbol.ReferenceIterator;
import ghidra.program.model.symbol.SourceType;
import ghidra.program.model.scalar.Scalar;
import java.io.File;
import java.io.PrintWriter;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.LinkedHashMap;
import java.util.Map;

public class ExportVsmAsyncRequestVtable extends GhidraScript {
    private static final long REQUEST_VFTABLE = 0x18035E638L;
    private static final long REQUEST_CONSTRUCTOR = 0x1800780D0L;
    private static final long ASYNC_SETUP = 0x180074880L;
    private static final long SESSION_WORKER = 0x180074D20L;
    private static final long RELATED_WORKER = 0x1800647F0L;
    private static final int MAX_VTABLE_SLOTS = 24;
    private static final int MAX_XREFS = 120;

    @Override
    public void run() throws Exception {
        String[] args = getScriptArgs();
        if (args.length < 1) {
            throw new IllegalArgumentException(
                "Usage: ExportVsmAsyncRequestVtable.java <output.md>");
        }
        File output = new File(args[0]);
        if (output.getParentFile() != null) output.getParentFile().mkdirs();

        Memory memory = currentProgram.getMemory();
        Address vftable = toAddr(Long.toHexString(REQUEST_VFTABLE));
        Address constructorAddress = toAddr(Long.toHexString(REQUEST_CONSTRUCTOR));

        try (PrintWriter out = new PrintWriter(Files.newBufferedWriter(
                output.toPath(), StandardCharsets.UTF_8))) {
            out.println("# VSM async partial-render request-object vftable trace");
            out.println();
            out.println("> Static Ghidra/PE analysis only. VSM.dll and S5API.dll are not executed.");
            out.println();
            out.println("- Program: `" + currentProgram.getName() + "`");
            out.println("- Architecture: `" +
                currentProgram.getLanguage().getLanguageID().getIdAsString() + "`");
            out.println("- Image base: `" + currentProgram.getImageBase() + "`");
            out.println("- Candidate request-object vftable: `" + vftable + "`");
            out.println("- Previously traced constructor/factory: `FUN_1800780D0`");
            out.println();

            out.println("## RTTI complete-object locator");
            out.println();
            Address colAddress = vftable.subtract(8);
            if (memory.contains(colAddress) && memory.contains(colAddress.add(23))) {
                long colPointer = memory.getLong(colAddress);
                Address col = toAddr(Long.toHexString(colPointer));
                out.println("- COL pointer stored at vftable - 8: `" + col + "`");
                if (memory.contains(col) && memory.contains(col.add(23))) {
                    int signature = memory.getInt(col);
                    int objectOffset = memory.getInt(col.add(4));
                    int constructorDisplacement = memory.getInt(col.add(8));
                    int typeDescriptorRva = memory.getInt(col.add(12));
                    int classDescriptorRva = memory.getInt(col.add(16));
                    int selfRva = memory.getInt(col.add(20));
                    out.println("- Signature: `0x" + Integer.toHexString(signature) + "`");
                    out.println("- Complete-object offset: `0x" +
                        Integer.toHexString(objectOffset) + "`");
                    out.println("- Constructor displacement: `0x" +
                        Integer.toHexString(constructorDisplacement) + "`");
                    out.println("- TypeDescriptor RVA: `0x" +
                        Integer.toHexString(typeDescriptorRva) + "`");
                    out.println("- ClassHierarchyDescriptor RVA: `0x" +
                        Integer.toHexString(classDescriptorRva) + "`");
                    out.println("- Self RVA: `0x" + Integer.toHexString(selfRva) + "`");
                    if (signature == 1) {
                        Address typeDescriptor = currentProgram.getImageBase()
                            .add(Integer.toUnsignedLong(typeDescriptorRva));
                        Address classDescriptor = currentProgram.getImageBase()
                            .add(Integer.toUnsignedLong(classDescriptorRva));
                        Address self = currentProgram.getImageBase()
                            .add(Integer.toUnsignedLong(selfRva));
                        out.println("- Resolved TypeDescriptor: `" + typeDescriptor + "`");
                        out.println("- Resolved ClassHierarchyDescriptor: `" +
                            classDescriptor + "`");
                        out.println("- Resolved self RVA address: `" + self + "`");
                        String typeName = readCString(typeDescriptor.add(16), 512);
                        out.println("- MSVC type name: " +
                            (typeName.isEmpty() ? "`<unreadable>`" : "`" + typeName + "`"));
                        if (memory.contains(classDescriptor) &&
                            memory.contains(classDescriptor.add(15))) {
                            int chdSignature = memory.getInt(classDescriptor);
                            int chdAttributes = memory.getInt(classDescriptor.add(4));
                            int baseCount = memory.getInt(classDescriptor.add(8));
                            int baseArrayRva = memory.getInt(classDescriptor.add(12));
                            Address baseArray = currentProgram.getImageBase()
                                .add(Integer.toUnsignedLong(baseArrayRva));
                            out.println("- Class hierarchy signature: `0x" +
                                Integer.toHexString(chdSignature) + "`");
                            out.println("- Class hierarchy attributes: `0x" +
                                Integer.toHexString(chdAttributes) + "`");
                            out.println("- Base-class descriptor count: " + baseCount);
                            out.println("- Base-class array: `" + baseArray + "`");
                        }
                    } else {
                        out.println("- Type name not decoded: this script resolves relative x64 RTTI only when COL signature is 1.");
                    }
                } else {
                    out.println("- COL pointer does not resolve to a readable 24-byte record.");
                }
            } else {
                out.println("- The expected COL qword is outside initialized memory.");
            }
            out.println();

            out.println("## Bounded vftable pointer window");
            out.println();
            out.println("The table length is not inferred from this bounded scan. Enumeration stops at the first pointer that does not resolve into an executable block.");
            out.println();
            out.println("| Slot | Byte offset | Pointer | Target function |");
            out.println("|---:|---:|---:|---|");
            LinkedHashMap<Address, Function> methods = new LinkedHashMap<>();
            int slotCount = 0;
            for (int slot = 0; slot < MAX_VTABLE_SLOTS; slot++) {
                monitor.checkCancelled();
                Address entry = vftable.add((long)slot * 8L);
                if (!memory.contains(entry) || !memory.contains(entry.add(7))) break;
                long pointer = memory.getLong(entry);
                if (pointer == 0L) {
                    out.printf("| %d | +0x%x | null | null |%n", slot, slot * 8);
                    continue;
                }
                Address target = toAddr(Long.toHexString(pointer));
                MemoryBlock block = memory.getBlock(target);
                Function function = functionAt(target);
                if (block == null || !block.isExecute()) {
                    out.printf("| %d | +0x%x | `%s` | non-executable target; stop |%n",
                        slot, slot * 8, target);
                    break;
                }
                slotCount++;
                out.printf("| %d | +0x%x | `%s` | %s |%n",
                    slot, slot * 8, target,
                    function == null ? "function not recovered" :
                        "`" + function.getName() + "` at `" + function.getEntryPoint() + "`");
                if (function != null) methods.put(function.getEntryPoint(), function);
            }
            out.println();
            out.println("- Executable entries recovered in bounded window: " + slotCount);
            out.println();

            out.println("## References to the vftable and constructor");
            out.println();
            out.println("| Target | Reference site | Type | Containing function |");
            out.println("|---|---:|---|---|");
            int referenceCount = dumpReferences(out, vftable, MAX_XREFS);
            referenceCount += dumpReferences(out, constructorAddress, MAX_XREFS);
            if (referenceCount == 0) {
                out.println("| - | - | no references recovered | - |");
            }
            out.println();

            out.println("## Constructor, setup and worker function references");
            out.println();
            long[] targetAddresses = {
                REQUEST_CONSTRUCTOR, ASYNC_SETUP,
                0x180079670L, 0x180079730L, 0x180079D70L, 0x180072FF0L,
                0x180079060L, 0x180079810L, 0x18007AAE0L, 0x18007A0E0L,
                0x180074A30L, SESSION_WORKER, RELATED_WORKER
            };
            String[] targetNames = {
                "FUN_1800780D0 request-object constructor/factory",
                "FUN_180074880 async request setup",
                "FUN_180079670 partial-render callable constructor",
                "FUN_180079730 task registration helper",
                "FUN_180079D70 scheduler/request wrapper construction",
                "FUN_180072FF0 scheduler singleton/runtime helper",
                "FUN_180079060 task wait/completion method (not callable invoke)",
                "FUN_180079810 stored-callable invocation wrapper",
                "FUN_18007AAE0 candidate continuation/invoker thunk",
                "FUN_18007A0E0 partial-render callable operator()",
                "FUN_180074A30 partial-render callback body",
                "FUN_180074D20 related VSM worker callback candidate",
                "FUN_1800647F0 related VSM worker candidate"
            };
            out.println("| Target | Caller | Reference site | Reference type |");
            out.println("|---|---|---:|---|");
            for (int i = 0; i < targetAddresses.length; i++) {
                Address target = toAddr(Long.toHexString(targetAddresses[i]));
                ReferenceIterator refs = currentProgram.getReferenceManager()
                    .getReferencesTo(target);
                int found = 0;
                while (refs.hasNext() && found < 40) {
                    monitor.checkCancelled();
                    Reference ref = refs.next();
                    Function caller = currentProgram.getFunctionManager()
                        .getFunctionContaining(ref.getFromAddress());
                    out.printf("| %s | %s | `%s` | %s |%n",
                        targetNames[i],
                        caller == null ? "-" : "`" + caller.getName() + "` at `" +
                            caller.getEntryPoint() + "`",
                        ref.getFromAddress(), ref.getReferenceType());
                    found++;
                }
                if (found == 0) {
                    out.printf("| %s | no references recovered | - | - |%n", targetNames[i]);
                }
            }
            out.println();

            out.println("## Decompilation of recovered vftable methods");
            out.println();
            DecompInterface decompiler = new DecompInterface();
            decompiler.setOptions(new DecompileOptions());
            decompiler.openProgram(currentProgram);
            try {
                int index = 0;
                for (Map.Entry<Address, Function> item : methods.entrySet()) {
                    monitor.checkCancelled();
                    Function function = item.getValue();
                    index++;
                    out.println("### Slot target " + index + ": `" + function.getName() +
                        "` at `" + function.getEntryPoint() + "`");
                    out.println();
                    out.println("- Prototype: `" + prototype(function) + "`");
                    ReferenceIterator refs = currentProgram.getReferenceManager()
                        .getReferencesTo(function.getEntryPoint());
                    int callXrefs = 0;
                    while (refs.hasNext() && callXrefs < 24) {
                        Reference ref = refs.next();
                        if (!ref.getReferenceType().isCall()) continue;
                        Function caller = currentProgram.getFunctionManager()
                            .getFunctionContaining(ref.getFromAddress());
                        out.println("- Direct call xref: " +
                            (caller == null ? "<unknown>" : caller.getName() + " at " +
                                caller.getEntryPoint()) + " / " + ref.getFromAddress());
                        callXrefs++;
                    }
                    DecompileResults result = decompiler.decompileFunction(function, 30, monitor);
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
                out.println("## Async task factories, stored callables, and callback callers");
                out.println();
                out.println("The RTTI result identifies the request object as MSVC std::_Task_async_state<void>. This pass decompiles the functions that create/copy that task state and the known setup/worker callers. A worker edge is accepted only when the decompiled dataflow shows the callable target or a concrete indirect-dispatch target.");
                out.println();

                long[] contextAddresses = {
                    0x180077db0L, 0x180077f40L, 0x1800780d0L,
                    0x180079670L, 0x180079060L, 0x18007a0e0L,
                    0x180079810L, 0x18007aae0L, 0x180079d70L,
                    0x180073c20L, 0x180073c90L, 0x1800737e0L, 0x180079f90L,
                    0x180073100L, 0x1800742c0L, 0x180073a80L,
                    0x180078620L, 0x180071270L, 0x1800792d0L,
                    0x180073420L, 0x180072ef0L, 0x180072f30L,
                    0x1800741c0L,
                    0x18007a320L, 0x18007a8d0L, 0x18007aa40L,
                    0x180078f70L, 0x18007a450L, 0x18007a7b0L,
                    0x180074880L, 0x180074a30L,
                    0x180074d20L, 0x180083660L,
                    0x18006a0d0L, 0x18008cc10L,
                    0x18006a050L, 0x180086480L, 0x180086c60L,
                    0x180087140L, 0x1800889c0L,
                    0x1800a06c0L, 0x180005c00L,
                    0x1800050e0L, 0x180005590L, 0x1800058a0L,
                    0x18009e3c0L, 0x180082380L,
                    0x180099010L, 0x18005e9c0L, 0x18005ebc0L,
                    0x180076410L, 0x1800765a0L, 0x1800772d0L,
                    0x18000bbf0L, 0x180084d40L,
                    0x1800a34b0L, 0x1800dfd0L, 0x1800a34a0L,
                    0x1800a3490L, 0x1800a3480L,
                    0x1800a3550L, 0x18009fef0L,
                    0x1800a3560L, 0x1800a3540L, 0x1800a3530L,
                    0x180088de0L, 0x180088cb0L,
                    0x180062ab0L, 0x180062300L, 0x1800698b0L,
                    0x180123d00L,
                    0x180076db0L, 0x180128fe0L,
                    0x1801294d0L, 0x180079730L, 0x180072ff0L,
                    0x18007d000L, 0x18006f500L,
                    0x180077c40L, 0x180074580L, 0x180150eb0L,
                    0x18007e930L, 0x18007eac0L,
                    0x18011ed50L, 0x180129130L,
                    0x18002d130L, 0x18002d190L, 0x18002d1f0L,
                    0x1800247e0L,
                    0x180030330L, 0x180030370L, 0x1800303b0L,
                    0x18002d5e0L, 0x18002d660L, 0x18002d6e0L, 0x18002d730L,
                    0x18002f800L, 0x18002f900L,
                    0x180081310L, 0x18007a170L, 0x1800647f0L
                };
                String[] contextLabels = {
                    "task-state/callable construction helper FUN_180077db0",
                    "task-state/callable construction helper FUN_180077f40",
                    "generic async task-state factory FUN_1800780d0",
                    "partial-render callable constructor FUN_180079670",
                    "async task-state wait/completion method FUN_180079060 (not callable invoke)",
                    "partial-render callable adapter invoke FUN_18007A0E0",
                    "stored-callable invocation wrapper FUN_180079810 (loads task +0x108 and calls callable vtable +0x10)",
                    "candidate async-invoker thunk FUN_18007AAE0 (loads wrapper +0x08 then tail-calls FUN_180079810)",
                    "PPL task-handle wrapper constructor FUN_180079D70",
                    "PPL task schedule/dispatch helper FUN_180073C20",
                    "Concurrency task continuation/scheduler bridge FUN_180073C90",
                    "Concurrency _Task_impl base subobject initializer FUN_1800737E0",
                    "Concurrency task callable/handle binder FUN_180079F90",
                    "Concurrency cancellation registration helper FUN_180073100",
                    "shared-task/continuation cleanup helper FUN_1800742C0",
                    "task-state flag/check helper FUN_180073A80",
                    "Concurrency _Task_impl and cancellation token registration FUN_180078620",
                    "Concurrency task argument/vector helper FUN_180071270",
                    "PPL task continuation dispose helper FUN_1800792D0",
                    "PPL scheduler work-item callback FUN_180073420",
                    "MSVC Concurrency _Threadpool_chore trampoline FUN_180072EF0",
                    "MSVC Concurrency _Schedule_chore registration helper FUN_180072F30",
                    "std::function wrapper builder for PPL TaskProcHandle closure FUN_1800741C0",
                    "PPL task-handle dispatch method FUN_18007A320",
                    "PPL task-handle completion/cleanup method FUN_18007A8D0",
                    "PPL task state query helper FUN_18007AA40",
                    "PPL task completion state update FUN_180078F70",
                    "PPL task-handle wrapper helper FUN_18007A450",
                    "PPL task-handle wrapper helper FUN_18007A7B0",
                    "partial-render async setup FUN_180074880",
                    "actual partial-render callback FUN_180074A30",
                    "region-render worker request/descriptor builder FUN_180074D20",
                    "region-render worker result/progress descriptor helper FUN_180083660",
                    "partial-render request builder branch FUN_18006A0D0",
                    "partial-render alternate request branch FUN_18008CC10",
                    "float-vector allocation/deep-copy helper FUN_18006A050",
                    "alternate request context copy helper FUN_180086480",
                    "alternate request state fallback helper FUN_180086C60",
                    "alternate request per-frame state preparation FUN_180087140",
                    "alternate request model-property lookup helper FUN_1800889C0",
                    "alternate request model processing/output stage FUN_1800A06C0",
                    "alternate request processing-state cleanup FUN_180005C00",
                    "sample-stream processor constructor FUN_1800050E0",
                    "sample-stream float-block read helper FUN_180005590",
                    "sample-stream current position/state helper FUN_1800058A0",
                    "S5Renderer::renderAsyncRegion parent method FUN_18009E3C0 (constructs lambda_3 and 32k-to-44.1k stream)",
                    "caller/region coordinator for renderAsyncRegion FUN_180082380",
                    "bounded sample parameter interpolation helper FUN_180099010",
                    "region timing conversion helper FUN_18005E9C0",
                    "region timing conversion helper FUN_18005EBC0",
                    "render-region result preparation helper FUN_180076410",
                    "render-region boundary helper FUN_1800765A0",
                    "render-region parameter setup helper FUN_1800772D0",
                    "sample-stream downstream block processing helper FUN_18000BBF0",
                    "sample-stream property/parameter lookup helper FUN_180084D40",
                    "S5Renderer renderGuideSound lambda_2 vtable slot +0x00 method FUN_1800A34B0",
                    "S5Renderer renderGuideSound lambda_2 vtable slot +0x08 method FUN_1800DFD0",
                    "S5Renderer renderGuideSound lambda_2 invoke slot +0x10 FUN_1800A34A0",
                    "S5Renderer renderGuideSound lambda_2 vtable slot +0x18 method FUN_1800A3490",
                    "S5Renderer renderGuideSound lambda_2 vtable slot +0x20 method FUN_1800A3480",
                    "S5Renderer renderAsyncRegion lambda_3 invoke thunk FUN_1800A3550",
                    "S5Renderer renderAsyncRegion lambda_3 output-block producer FUN_18009FEF0",
                    "renderAsyncRegion lambda_3 std::function copy helper FUN_1800A3560",
                    "renderAsyncRegion lambda_3 RTTI accessor FUN_1800A3540",
                    "renderAsyncRegion lambda_3 destroy helper FUN_1800A3530",
                    "alternate input-row transformer FUN_180088DE0",
                    "alternate input-row finalizer FUN_180088CB0",
                    "standard voice-engine float-output vector initializer FUN_180062AB0",
                    "standard voice-engine float-output vector append helper FUN_180062300",
                    "standard voice-engine output vector finalizer FUN_1800698B0",
                    "alternate request render-state resolver FUN_180123D00",
                    "partial-render downstream helper FUN_180076DB0",
                    "partial-render downstream helper FUN_180128FE0",
                    "partial-render request-record builder FUN_1801294D0",
                    "async task registration helper FUN_180079730",
                    "Concurrency runtime singleton / InitOnce-TLS initialization accessor FUN_180072FF0",
                    "shared-task ownership transfer FUN_18007D000",
                    "partial-render frame helper FUN_18006F500",
                    "partial-render session constructor helper FUN_180077C40",
                    "partial-render session destroy helper FUN_180074580",
                    "session cancellation/shared-state helper FUN_180150EB0",
                    "task-state helper FUN_18007e930",
                    "task-state helper FUN_18007eac0",
                    "additional async setup caller FUN_18011ED50",
                    "additional async setup caller FUN_180129130",
                    "VSM Sequence rendererConcurrency getter export",
                    "VSM Sequence defaultRendererConcurrency getter export",
                    "VSM Sequence setRendererConcurrency setter export",
                    "exported MIDI-part partial-render async wrapper and direct callers",
                    "VSM RendererObserver create export",
                    "VSM RendererObserver destroy export",
                    "VSM RendererObserver setContext export",
                    "VSM Sequence addRendererObserver export",
                    "VSM Sequence removeRendererObserver export",
                    "VSM Sequence canInvokeRendererObservers export",
                    "VSM Sequence invokeRendererObservers export",
                    "VSM Sequence createPartialRenderer export",
                    "VSM Sequence destroyPartialRenderer export",
                    "S5Renderer region-render outer worker/coordinator FUN_180081310",
                    "related worker caller FUN_18007A170",
                    "related worker candidate FUN_1800647F0"
                };
                for (int i = 0; i < contextAddresses.length; i++) {
                    monitor.checkCancelled();
                    Address address = toAddr(Long.toHexString(contextAddresses[i]));
                    Function function = functionAt(address);
                    if (function == null) {
                        function = recoverFunctionAt(address);
                    }
                    out.println("### " + contextLabels[i]);
                    out.println();
                    if (function == null) {
                        out.println("- Function was not recovered at " + address + ".");
                        out.println();
                        continue;
                    }
                    out.println("- Entry: " + function.getEntryPoint());
                    out.println("- Prototype: " + prototype(function));

                    ReferenceIterator refs = currentProgram.getReferenceManager()
                        .getReferencesTo(function.getEntryPoint());
                    int callerCount = 0;
                    while (refs.hasNext() && callerCount < 32) {
                        Reference ref = refs.next();
                        if (!ref.getReferenceType().isCall()) continue;
                        Function caller = currentProgram.getFunctionManager()
                            .getFunctionContaining(ref.getFromAddress());
                        out.println("- Direct caller: " +
                            (caller == null ? "<unknown>" : caller.getName() + " at " +
                                caller.getEntryPoint()) + " / " + ref.getFromAddress());
                        callerCount++;
                    }
                    if (callerCount == 0) out.println("- No direct call xref recovered.");

                    InstructionIterator instructions =
                        currentProgram.getListing().getInstructions(function.getBody(), true);
                    int instructionCount = 0;
                    while (instructions.hasNext() && instructionCount < 160) {
                        monitor.checkCancelled();
                        Instruction instruction = instructions.next();
                        out.println("- " + instruction.getAddress() + ": " +
                            instruction.toString());
                        instructionCount++;
                    }
                    if (instructions.hasNext()) out.println("- Instruction listing truncated at 160 instructions.");

                    DecompileResults contextResult =
                        decompiler.decompileFunction(function, 45, monitor);
                    if (contextResult != null && contextResult.decompileCompleted() &&
                        contextResult.getDecompiledFunction() != null) {
                        out.println();
                        out.println("\u0060\u0060\u0060c");
                        out.println(contextResult.getDecompiledFunction().getC());
                        out.println("\u0060\u0060\u0060");
                    } else {
                        out.println("- Decompilation unavailable: " +
                            (contextResult == null ? "no result" : contextResult.getErrorMessage()));
                    }
                    out.println();
                }

                out.println("## Stored callable adapter vftables");
                out.println();
                out.println("Task-state constructors embed std::_Func_impl_no_alloc callable adapters at task +0xD0, store one captured pointer at task +0xD8, and set the task's callable subobject pointer to task +0x108. The tables below are the concrete adapter vftables written by the traced constructors. Their executable entries are decompiled to identify the invoke/operator() body rather than infer a worker from nearby call references.");
                out.println();
                long[] callableVftables = {
                    0x18035e600L,
                    0x18035f6c0L, 0x18035f6f8L,
                    0x18035e4f8L, 0x18035e5b0L, 0x18035e670L,
                    0x18035e528L, 0x18035e470L, 0x18035e7a0L,
                    0x18035e698L, 0x18035e750L, 0x18035e818L,
                    0x18035e9c8L, 0x18035eab0L,
                    0x18035e540L, 0x18035e888L,
                    0x18035ea00L, 0x18035ea38L,
                    0x18035a5c0L
                };
                String[] callableLabels = {
                    "Partial-render task callable (constructed by FUN_180079670)",
                    "S5Renderer::renderAsyncRegion lambda_3 std::function vftable",
                    "S5Renderer::renderGuideSound lambda_2 std::function vftable (constructed by FUN_1800A06C0)",
                    "PPLTaskHandle / initial task wrapper vftable (installed in FUN_180079D70)",
                    "PPLTaskHandle initial wrapper base vftable",
                    "Concurrency _Task_impl<unsigned char> vftable (FUN_180078620)",
                    "Concurrency _CancellationTokenCallback vftable (FUN_180078620)",
                    "Concurrency task request/cancel-state vftable",
                    "Concurrency continuation callback vftable (FUN_180073C90)",
                    "Candidate async-invoker host vftable A; slot +0x10 contains FUN_18007AAE0",
                    "Candidate async-invoker host vftable B; slot +0x10 contains FUN_18007AAE0",
                    "Candidate async-invoker host vftable C; slot +0x10 contains FUN_18007AAE0",
                    "Candidate async-invoker host vftable D; slot +0x10 contains FUN_18007AAE0",
                    "Candidate async-invoker host vftable E; slot +0x10 contains FUN_18007AAE0",
                    "Renderer::start lambda_1 (FUN_180077db0)",
                    "Renderer::start lambda_2 (FUN_180077f40)",
                    "RendererManager::addRequest lambda_1 (FUN_18007e930)",
                    "RendererManager::startAsyncRendering lambda_1 (FUN_18007eac0)",
                    "VSM RendererObserver object vftable"
                };
                for (int tableIndex = 0; tableIndex < callableVftables.length; tableIndex++) {
                    monitor.checkCancelled();
                    Address table = toAddr(Long.toHexString(callableVftables[tableIndex]));
                    out.println("### " + callableLabels[tableIndex]);
                    out.println();
                    out.println("- Vftable: " + table);
                    Address callableColAddress = table.subtract(8);
                    if (memory.contains(callableColAddress) && memory.contains(callableColAddress.add(23))) {
                        long colPointer = memory.getLong(callableColAddress);
                        Address col = toAddr(Long.toHexString(colPointer));
                        if (memory.contains(col) && memory.contains(col.add(23))) {
                            int signature = memory.getInt(col);
                            int typeRva = memory.getInt(col.add(12));
                            out.println("- RTTI COL: " + col + " / signature 0x" +
                                Integer.toHexString(signature));
                            if (signature == 1) {
                                Address typeDescriptor = currentProgram.getImageBase()
                                    .add(Integer.toUnsignedLong(typeRva));
                                String typeName = readCString(typeDescriptor.add(16), 768);
                                out.println("- MSVC callable type: " +
                                    (typeName.isEmpty() ? "<unreadable>" : typeName));
                            }
                        }
                    }

                    LinkedHashMap<Address, Function> callableMethods = new LinkedHashMap<>();
                    out.println();
                    out.println("| Slot | Byte offset | Target | Recovered function |");
                    out.println("|---:|---:|---:|---|");
                    for (int slot = 0; slot < 12; slot++) {
                        Address entry = table.add((long)slot * 8L);
                        if (!memory.contains(entry) || !memory.contains(entry.add(7))) break;
                        long pointer = memory.getLong(entry);
                        if (pointer == 0L) {
                            out.printf("| %d | +0x%x | null | null |%n", slot, slot * 8);
                            continue;
                        }
                        Address target = toAddr(Long.toHexString(pointer));
                        MemoryBlock targetBlock = memory.getBlock(target);
                        if (targetBlock == null || !targetBlock.isExecute()) {
                            out.printf("| %d | +0x%x | %s | non-executable; stop |%n",
                                slot, slot * 8, target);
                            break;
                        }
                        Function method = functionAt(target);
                        out.printf("| %d | +0x%x | %s | %s |%n",
                            slot, slot * 8, target,
                            method == null ? "function not recovered" : method.getName());
                        if (method != null) callableMethods.put(method.getEntryPoint(), method);
                    }
                    out.println();

                    out.println("#### Vftable and invoker-slot references");
                    out.println();
                    out.println("| Target | Reference site | Type | Containing function |");
                    out.println("|---|---:|---|---|");
                    int tableXrefs = dumpReferences(out, table, 80);
                    if (memory.contains(table.add(16)) && memory.contains(table.add(23))) {
                        long invokePointer = memory.getLong(table.add(16));
                        if (invokePointer != 0L) {
                            Address invokeSlotTarget = toAddr(Long.toHexString(invokePointer));
                            out.println("- Slot +0x10 target: " + invokeSlotTarget);
                            tableXrefs += dumpReferences(out, invokeSlotTarget, 80);
                        }
                    }
                    if (tableXrefs == 0) out.println("| - | - | no references recovered | - |");
                    out.println();

                    int methodIndex = 0;
                    for (Map.Entry<Address, Function> item : callableMethods.entrySet()) {
                        monitor.checkCancelled();
                        Function method = item.getValue();
                        methodIndex++;
                        out.println("#### Callable method " + methodIndex + ": " +
                            method.getName() + " at " + method.getEntryPoint());
                        out.println();
                        out.println("- Prototype: " + prototype(method));
                        ReferenceIterator methodRefs =
                            currentProgram.getReferenceManager().getReferencesTo(method.getEntryPoint());
                        int callerCount = 0;
                        while (methodRefs.hasNext() && callerCount < 24) {
                            Reference ref = methodRefs.next();
                            if (!ref.getReferenceType().isCall()) continue;
                            Function caller = currentProgram.getFunctionManager()
                                .getFunctionContaining(ref.getFromAddress());
                            out.println("- Direct call xref: " +
                                (caller == null ? "<unknown>" : caller.getName() + " at " +
                                    caller.getEntryPoint()) + " / " + ref.getFromAddress());
                            callerCount++;
                        }
                        DecompileResults callableResult =
                            decompiler.decompileFunction(method, 45, monitor);
                        if (callableResult != null && callableResult.decompileCompleted() &&
                            callableResult.getDecompiledFunction() != null) {
                            out.println();
                            out.println(callableResult.getDecompiledFunction().getC());
                        } else {
                            out.println("- Decompilation unavailable: " +
                                (callableResult == null ? "no result" : callableResult.getErrorMessage()));
                        }
                        out.println();
                    }
                }
            } finally {
                decompiler.dispose();
            }

            out.println("## Concurrency scheduler singleton and object storage");
            out.println();
            out.println("The scheduler/context pointer assigned by FUN_1800737E0 to task-implementation +0x130 is sourced from the three-qword registration state passed through FUN_180079730/FUN_180079D70. FUN_180072FF0 is the initialization/accessor path. The addresses below are emitted separately so the static image contents, references, and runtime initialization sites can be reviewed without assigning a class name from field offsets.");
            out.println();
            long[] schedulerGlobals = {
                0x18041bdf0L, 0x18041bdf8L, 0x18041be08L,
                0x18041be10L, 0x18041bcbcL
            };
            String[] schedulerGlobalLabels = {
                "scheduler-context pointer global DAT_18041BDF0",
                "scheduler-context BSS object DAT_18041BDF8",
                "InitOnce/control object DAT_18041BE08",
                "runtime/TLS init state DAT_18041BE10",
                "TLS index DAT_18041BCBC"
            };
            out.println("| Global | Address | Image qword | Memory block |");
            out.println("|---|---:|---:|---|");
            for (int i = 0; i < schedulerGlobals.length; i++) {
                monitor.checkCancelled();
                Address globalAddress = toAddr(Long.toHexString(schedulerGlobals[i]));
                String qword = "<unmapped>";
                String blockName = "<unmapped>";
                if (memory.contains(globalAddress) && memory.contains(globalAddress.add(7))) {
                    qword = "0x" + Long.toHexString(memory.getLong(globalAddress));
                    MemoryBlock block = memory.getBlock(globalAddress);
                    if (block != null) blockName = block.getName() +
                        (block.isInitialized() ? " (file-backed)" : " (uninitialized/BSS)");
                }
                out.printf("| %s | %s | %s | %s |%n",
                    schedulerGlobalLabels[i], globalAddress, qword, blockName);
            }
            out.println();
            out.println("### Global references");
            out.println();
            out.println("| Global target | Reference site | Type | Containing function |");
            out.println("|---|---:|---|---|");
            int globalReferenceCount = 0;
            for (long globalValue : schedulerGlobals) {
                Address target = toAddr(Long.toHexString(globalValue));
                globalReferenceCount += dumpReferences(out, target, 80);
            }
            if (globalReferenceCount == 0) {
                out.println("| - | - | no references recovered | - |");
            }
            out.println();

            out.println("## Interpretation boundary");
            out.println();
            out.println("- A type name and vftable slot list identify the request object, not by themselves its scheduler semantics.");
            out.println("- A callback relationship is reported only when a concrete constructor/vtable/worker reference or call edge supports it.");
            out.println("- Absence of a direct xref does not exclude a callback stored through an opaque function pointer, task object, or runtime registration.");
            out.println("- No S5API owner/table call is inferred from a coincidentally matching numeric offset.");
        }
        println("Async request-object vftable report written: " + output.getAbsolutePath());
    }

    private int dumpReferences(PrintWriter out, Address target, int limit) throws Exception {
        ReferenceIterator refs = currentProgram.getReferenceManager().getReferencesTo(target);
        int count = 0;
        while (refs.hasNext() && count < limit) {
            monitor.checkCancelled();
            Reference ref = refs.next();
            Function owner = currentProgram.getFunctionManager()
                .getFunctionContaining(ref.getFromAddress());
            out.printf("| `%s` | `%s` | %s | %s |%n",
                target,
                ref.getFromAddress(),
                ref.getReferenceType(),
                owner == null ? "-" : "`" + owner.getName() + "` at `" +
                    owner.getEntryPoint() + "`");
            count++;
        }
        return count;
    }

    private Function functionAt(Address address) {
        Function function = currentProgram.getFunctionManager().getFunctionAt(address);
        if (function == null) {
            function = currentProgram.getFunctionManager().getFunctionContaining(address);
        }
        return function;
    }

    /**
     * Some direct-call targets in vendor PE files are not auto-discovered as
     * function entries by the initial analyzer. If the address is executable
     * code and no containing function exists, disassemble from the known call
     * target and create an analysis function so its body can be reviewed.
     */
    private Function recoverFunctionAt(Address address) throws Exception {
        if (!currentProgram.getMemory().contains(address)) return null;
        Instruction instruction = currentProgram.getListing().getInstructionAt(address);
        if (instruction == null) {
            disassemble(address);
            instruction = currentProgram.getListing().getInstructionAt(address);
        }
        if (instruction == null) return null;

        String name = "FUN_" + address.toString().replace(":", "_");
        try {
            return currentProgram.getFunctionManager().createFunction(
                name, address, null, SourceType.ANALYSIS);
        } catch (Exception creationFailure) {
            Function recovered = functionAt(address);
            if (recovered != null) return recovered;
            throw creationFailure;
        }
    }

    private String prototype(Function function) {
        StringBuilder value = new StringBuilder();
        value.append(function.getReturnType().getDisplayName()).append(" ")
            .append(function.getName()).append("(");
        ghidra.program.model.listing.Parameter[] parameters = function.getParameters();
        for (int i = 0; i < parameters.length; i++) {
            if (i > 0) value.append(", ");
            value.append(parameters[i].getDataType().getDisplayName());
        }
        return value.append(")").toString();
    }

    private String readCString(Address start, int maximum) throws Exception {
        StringBuilder result = new StringBuilder();
        for (int i = 0; i < maximum; i++) {
            Address current = start.add(i);
            if (!currentProgram.getMemory().contains(current)) break;
            int value = currentProgram.getMemory().getByte(current) & 0xff;
            if (value == 0) break;
            if (value < 0x20 || value > 0x7e) return "";
            result.append((char)value);
        }
        return result.toString();
    }
}
