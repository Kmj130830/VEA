// Focused static trace of the VAE audio-engine partial-render API and callback accessors.
// The VAE module is analyzed independently from VSM/S5API; this script does not assert
// an interface identity unless a concrete call/dataflow edge supports it.
import ghidra.app.decompiler.DecompInterface;
import ghidra.app.decompiler.DecompileOptions;
import ghidra.app.decompiler.DecompileResults;
import ghidra.app.script.GhidraScript;
import ghidra.program.model.address.Address;
import ghidra.program.model.listing.Function;
import ghidra.program.model.symbol.Reference;
import ghidra.program.model.symbol.ReferenceIterator;
import java.io.File;
import java.io.PrintWriter;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

public class ExportVaePartialRendererTrace extends GhidraScript {
    private static final long[] TARGETS = {
        0x18007A4A0L, // VAEInitialize
        0x18007A530L, // VAEMixdownToFile
        0x18007A5D0L, // VAEPartialRendererCallback
        0x18007A670L, // VAERenderWaveDataParams
        0x18007A800L, // VAESetAudioEngineContext
        0x18007ACB0L, // VAEStartEngine
        0x1800799E0L, // VAECreateAudioBufferList
        0x180079780L, // VAEAddAudioBuffer
        0x180067650L, // VAEPartialRendererCallback target
        0x180067660L, // adjacent internal render/audio callback helper
        0x180068A40L, // VAESetAudioEngineContext target
        0x1800692A0L, // AudioEngine setupGuideSound callback assignment / engine initialization
        0x180064FE0L, // std::function implementation construction/copy helper
        0x180064A4AL, // AudioEngine callback/function-object destruction path
        0x1800650C0L, // std::_Func_impl_no_alloc invoke adapter
        0x1800630B0L, // callback result-record builder and AudioEngine queue insertion
        0x180077600L, // 0x48-byte callback result record population
        0x1800776E0L, // callback result record cleanup
        0x180077AC0L, // callback result time/range metadata helper
        0x1800632F0L, // AudioEngine result pointer vector growth
        0x180066CD0L, // AudioEngine mixdown / file output helper
        0x18007A990L, // VAESetGuideSound calls the AudioEngine callback function object
        0x1800799A0L, // VAEClearGuideSound, keyed record removal
        0x1800799C0L, // VAEClearGuideSoundAll, bulk record removal
        0x18007AA40L, // VAESetGuideSoundTime
        0x180065920L, // keyed AudioEngine callback-record maintenance/removal
        0x180065A80L, // bulk AudioEngine callback-record maintenance/removal
        0x180068F0FL, // AudioEngine mode transition and callback-record clearing
        0x1800692A8L, // AudioEngine callback vector relocation and callback replacement
        0x180069670L, // AudioEngine render mode/frame state update
        0x180068B50L, // internal guide-sound time update target
        0x180080BA7L, // AudioEngine callback result collection lock
        0x180080BADL  // AudioEngine callback result collection unlock
    };
    private static final String[] NAMES = {
        "VAEInitialize",
        "VAEMixdownToFile",
        "VAEPartialRendererCallback",
        "VAERenderWaveDataParams",
        "VAESetAudioEngineContext",
        "VAEStartEngine",
        "VAECreateAudioBufferList",
        "VAEAddAudioBuffer",
        "VAEPartialRendererCallback internal getter target",
        "adjacent VAE internal helper",
        "VAESetAudioEngineContext internal target",
        "AudioEngine setupGuideSound callback assignment / engine initialization",
        "std::function implementation object construction/copy helper",
        "AudioEngine callback/function-object destruction path",
        "std::_Func_impl_no_alloc invoke adapter (FUN_1800650C0)",
        "callback result-record builder and AudioEngine queue insertion (FUN_1800630B0)",
        "0x48-byte callback result record population (FUN_180077600)",
        "callback result record cleanup (FUN_1800776E0)",
        "callback result timing/range metadata helper (FUN_180077AC0)",
        "AudioEngine callback result pointer vector growth (FUN_1800632F0)",
        "AudioEngine mixdown / file output helper (FUN_180066CD0)",
        "VAESetGuideSound callback invocation entry",
        "VAEClearGuideSound keyed record update/shorten path",
        "VAEClearGuideSoundAll bulk record update/shorten path",
        "VAESetGuideSoundTime export",
        "keyed AudioEngine callback-record maintenance/removal (FUN_180065920)",
        "bulk AudioEngine callback-record maintenance/removal (FUN_180065A80)",
        "AudioEngine mode transition / callback-record clearing path",
        "AudioEngine callback-record vector relocation and callback replacement (FUN_1800692A8)",
        "AudioEngine render mode/frame state update (FUN_180069670)",
        "internal guide-sound time update target",
        "AudioEngine callback result collection lock",
        "AudioEngine callback result collection unlock"
    };

    @Override
    public void run() throws Exception {
        String[] args = getScriptArgs();
        if (args.length < 1) {
            throw new IllegalArgumentException(
                "Usage: ExportVaePartialRendererTrace.java <output.md>");
        }
        File output = new File(args[0]);
        if (output.getParentFile() != null) output.getParentFile().mkdirs();

        DecompInterface decompiler = new DecompInterface();
        decompiler.setOptions(new DecompileOptions());
        decompiler.openProgram(currentProgram);
        try (PrintWriter out = new PrintWriter(Files.newBufferedWriter(
                output.toPath(), StandardCharsets.UTF_8))) {
            out.println("# VAE audio-engine / partial-render API trace");
            out.println();
            out.println("> Static Ghidra/PE analysis only. VAE.dll was not executed.");
            out.println();
            out.println("- Program: " + currentProgram.getName());
            out.println("- Architecture: " +
                currentProgram.getLanguage().getLanguageID().getIdAsString());
            out.println("- Image base: " + currentProgram.getImageBase());
            out.println("- Global VAE engine pointer observed in export thunks: 0x1800F2288");
            out.println();

            for (int i = 0; i < TARGETS.length; i++) {
                monitor.checkCancelled();
                Address address = toAddr(Long.toHexString(TARGETS[i]));
                Function function = currentProgram.getFunctionManager().getFunctionAt(address);
                if (function == null) {
                    function = currentProgram.getFunctionManager().getFunctionContaining(address);
                }
                out.println("## " + NAMES[i] + " at " + address);
                out.println();
                if (function == null) {
                    out.println("- Function not recovered at this address.");
                    out.println();
                    continue;
                }
                out.println("- Recovered function: " + function.getName());
                out.println("- Entry: " + function.getEntryPoint());
                out.println("- Prototype: " + prototype(function));
                out.println();
                out.println("### Direct references");
                out.println();
                ReferenceIterator refs =
                    currentProgram.getReferenceManager().getReferencesTo(function.getEntryPoint());
                int count = 0;
                while (refs.hasNext() && count < 100) {
                    monitor.checkCancelled();
                    Reference ref = refs.next();
                    Function owner = currentProgram.getFunctionManager()
                        .getFunctionContaining(ref.getFromAddress());
                    out.println("- " + ref.getFromAddress() + " (" + ref.getReferenceType() +
                        ") from " + (owner == null ? "<unknown>" :
                            owner.getName() + " at " + owner.getEntryPoint()));
                    count++;
                }
                if (count == 0) out.println("- No references recovered.");
                out.println();

                DecompileResults result = decompiler.decompileFunction(function, 60, monitor);
                if (result != null && result.decompileCompleted() &&
                    result.getDecompiledFunction() != null) {
                    out.println(result.getDecompiledFunction().getC());
                } else {
                    out.println("- Decompilation unavailable: " +
                        (result == null ? "no result" : result.getErrorMessage()));
                }
                out.println();
            }

            out.println("## Interpretation boundary");
            out.println();
            out.println("- VAEPartialRendererCallback is reported separately from the address it returns through.");
            out.println("- VAERenderWaveDataParams and VAESetAudioEngineContext are examined as VAE exports, not presumed to implement the VSM callback's seventh-argument interface.");
            out.println("- A connection to VSM is accepted only if VSM/VOCALOID host callsites or concrete shared object/vtable provenance establish it.");
            out.println("- Audio placement, buffer-list, and mixdown exports do not alone prove that their buffers are generated singing audio.");
        } finally {
            decompiler.dispose();
        }
        println("VAE partial-render trace written: " + output.getAbsolutePath());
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
}