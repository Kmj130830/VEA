package com.kmj.vea.engine

import com.kmj.vea.data.VeaProject
import com.kmj.vea.data.VeaTrack
import java.io.File
import java.io.OutputStream
import java.net.URI

data class VoicebankDescriptor(
    val id: String,
    val displayName: String,
    val engineFamily: String,
    val sourceUri: String,
    val languages: List<String> = emptyList()
)

/**
 * Reconstructs the persisted voicebank binding for a track.
 *
 * The returned descriptor only identifies the installed package. Renderer
 * availability must still be checked by the selected SynthesisEngine.
 */
fun VeaTrack.voicebankDescriptorOrNull(): VoicebankDescriptor? {
    if (singerId.isBlank() || singerSourceUri.isBlank()) return null

    val languages = when (singerId) {
        "ai_megpoid_v7" -> listOf("Japanese", "English", "Chinese")
        else -> emptyList()
    }
    val engineFamily = when (singerId) {
        "ai_megpoid_v7" -> "VOCALOID7"
        else -> "unknown"
    }

    return VoicebankDescriptor(
        id = singerId,
        displayName = singerName,
        engineFamily = engineFamily,
        sourceUri = singerSourceUri,
        languages = languages
    )
}

data class EngineStatus(
    val engineName: String,
    val isAvailable: Boolean,
    val message: String
)

interface SynthesisEngine {
    fun status(): EngineStatus

    suspend fun render(
        project: VeaProject,
        voicebank: VoicebankDescriptor,
        output: OutputStream
    )
}

/**
 * Integration boundary for native, on-device VOCALOID AI rendering.
 *
 * The ARM64 JNI bridge is now built into the app. It currently implements
 * only a recovered Korean-input canonicalization primitive; no Yamaha G2P
 * phoneme engine or VOCALOID singing renderer is available yet.
 */
class VocaloidAiEngineAdapter(
    private val packageRegistry: VoicebankModelPackageRegistry =
        VoicebankModelPackageRegistry.withMegpoidV7(),
    private val g2paVersionProvider: G2paJapaneseVoiceBankVersionProvider? = null
) : SynthesisEngine {
    companion object {
        /**
         * Creates an adapter whose G2PA VoiceBank version source comes from
         * the verified manifest held by an installed Megpoid package.
         */
        fun withInstalledMegpoid(
            installedPackage: MegpoidV7PackageInstaller.InstalledPackage,
            packageRegistry: VoicebankModelPackageRegistry =
                VoicebankModelPackageRegistry.withMegpoidV7()
        ): VocaloidAiEngineAdapter = VocaloidAiEngineAdapter(
            packageRegistry = packageRegistry,
            g2paVersionProvider = installedPackage.g2paVoiceBankVersionProvider()
        )
    }

    /**
     * Plans the Japanese G2PA post-segment tail writes for one real track
     * cursor chain. The range and manager language are supplied by the
     * caller that owns native segmentation state; this method does not
     * invent cursor advancement or phoneme timing.
     */
    fun planJapaneseNasalTailUpdates(
        track: VeaTrack,
        cursorNotes: List<G2paNoteSnapshot>,
        range: G2paJapaneseNasalTailRange,
        managerLanguageId: Int
    ): G2paJapaneseNasalTailUpdatePlan {
        require(track.kind != "AUDIO") {
            "Audio tracks cannot request Japanese G2PA phoneme updates."
        }
        requireJapaneseManagerLanguageId(managerLanguageId)
        return G2paJapaneseNasalTailUpdatePlanner.plan(
            cursorNotes = cursorNotes,
            range = range,
            managerLanguageId = managerLanguageId,
            voiceBankId = track.singerId,
            versionProvider = g2paVersionProvider
        )
    }

    /**
     * Plans the Japanese tail pass against a Part-bound G2PA Note chain and
     * resolves each planned cursor index back to its stable editor Note ID.
     *
     * [consumedNoteCount] is the count returned by the preceding inner
     * SyllableSegArray application. It is bounded to this same-posTick chain;
     * no next chronological Note outside the chain is consulted as context.
     */
    fun planJapaneseNasalTailUpdates(
        track: VeaTrack,
        cursorChain: G2paNoteCursorChain,
        startCursorIndex: Int,
        consumedNoteCount: Int,
        managerLanguageId: Int
    ): G2paBoundJapaneseNasalTailUpdatePlan {
        require(track.kind != "AUDIO") {
            "Audio tracks cannot request Japanese G2PA phoneme updates."
        }
        requireJapaneseManagerLanguageId(managerLanguageId)
        val range = G2paJapaneseNasalTailRangePlanner.plan(
            cursorNoteCount = cursorChain.nodes.size,
            startCursorIndex = startCursorIndex,
            consumedNoteCount = consumedNoteCount
        )
        return planJapaneseNasalTailUpdates(
            track = track,
            cursorNotes = cursorChain.snapshots,
            range = range,
            managerLanguageId = managerLanguageId
        ).bindTo(cursorChain)
    }

    /**
     * Plans one Japanese G2PA inner SyllableSegArray from a stable starting
     * Note ID. The returned nextCursorNoteId is the first unconsumed Note in
     * the same Part/posTick chain, or null when the native cursor would end.
     *
     * This models only the per-segment update loop. The Japanese manager's
     * post-segment nasal-tail pass remains a separate required operation.
     */
    fun planJapaneseSyllableSegArrayApplication(
        track: VeaTrack,
        cursorChain: G2paNoteCursorChain,
        startNoteId: String,
        selectedSegments: G2paSyllableSegArray,
        managerLanguageId: Int
    ): G2paBoundSyllableSegArrayApplicationPlan {
        require(track.kind != "AUDIO") {
            "Audio tracks cannot request Japanese G2PA syllable updates."
        }
        requireJapaneseManagerLanguageId(managerLanguageId)
        val startCursorIndex = cursorChain.cursorIndexOf(startNoteId)
            ?: throw IllegalArgumentException(
                "Starting Note '$startNoteId' is not in the supplied MidiPart cursor chain."
            )
        val plan = G2paSyllableSegArrayPlanner.plan(
            selectedSegments = selectedSegments,
            cursorNotes = cursorChain.snapshots,
            startCursorIndex = startCursorIndex,
            managerLanguageId = managerLanguageId
        )
        return plan.bindTo(cursorChain, startNoteId)
    }

    /**
     * Plans a selected, language-tagged VSM candidate without losing its
     * source candidate index. The selected candidate's language ID must
     * agree with the language manager requested by the caller.
     *
     * Candidate priority/fallback selection is intentionally external: this
     * method consumes an explicitly selected index and never chooses one.
     */
    fun planJapaneseSyllableSegArrayApplication(
        track: VeaTrack,
        cursorChain: G2paNoteCursorChain,
        startNoteId: String,
        candidate: G2paSelectedSyllableSegCandidate,
        managerLanguageId: Int
    ): G2paBoundSyllableSegArrayApplicationPlan {
        require(candidate.languageId == managerLanguageId) {
            "Selected G2PA candidate language ID does not match the requested manager."
        }
        return planJapaneseSyllableSegArrayApplication(
            track = track,
            cursorChain = cursorChain,
            startNoteId = startNoteId,
            selectedSegments = candidate.syllableSegArray,
            managerLanguageId = managerLanguageId
        ).copy(
            selectedCandidateIndex = candidate.candidateIndex,
            selectedCandidateLanguageId = candidate.languageId
        )
    }

    /**
     * Creates the ordered Japanese G2PA plan from an explicitly indexed
     * CandidateSyllableArray entry and post-segment Note state.
     *
     * [postSegmentSnapshotsByNoteId] must be captured after the segment
     * setter stage. This composes the two planner stages in native order,
     * but does not execute either native setter or fabricate updated state.
     */
    fun planJapaneseSyllableProcessing(
        track: VeaTrack,
        cursorChain: G2paNoteCursorChain,
        startNoteId: String,
        candidates: G2paCandidateSyllableArray,
        candidateIndex: Int,
        postSegmentSnapshotsByNoteId: Map<String, G2paNoteSnapshot>,
        managerLanguageId: Int
    ): G2paJapaneseSyllableProcessingPlan {
        val selectedCandidate = candidates.select(candidateIndex)
        val segmentPlan = planJapaneseSyllableSegArrayApplication(
            track = track,
            cursorChain = cursorChain,
            startNoteId = startNoteId,
            candidate = selectedCandidate,
            managerLanguageId = managerLanguageId
        )
        val tailPlan = planJapaneseNasalTailUpdates(
            track = track,
            cursorChain = cursorChain,
            segmentPlan = segmentPlan,
            postSegmentSnapshotsByNoteId = postSegmentSnapshotsByNoteId,
            managerLanguageId = managerLanguageId
        )
        return G2paJapaneseSyllableProcessingPlan(
            partId = cursorChain.partId,
            positionTick = cursorChain.positionTick,
            candidateIndex = selectedCandidate.candidateIndex,
            languageId = selectedCandidate.languageId,
            segmentApplication = segmentPlan,
            nasalTail = tailPlan
        )
    }

    /**
     * Builds the ordered, stable-Note-ID write request batch for the Japanese
     * G2PA path. This is the closest portable boundary to the recovered
     * setters; it does not mutate VeaNote data or call native VSM.
     */
    fun planJapaneseNoteWriteRequests(
        track: VeaTrack,
        cursorChain: G2paNoteCursorChain,
        startNoteId: String,
        candidates: G2paCandidateSyllableArray,
        candidateIndex: Int,
        postSegmentSnapshotsByNoteId: Map<String, G2paNoteSnapshot>,
        managerLanguageId: Int
    ): G2paJapaneseNoteWriteBatch {
        val processingPlan = planJapaneseSyllableProcessing(
            track = track,
            cursorChain = cursorChain,
            startNoteId = startNoteId,
            candidates = candidates,
            candidateIndex = candidateIndex,
            postSegmentSnapshotsByNoteId = postSegmentSnapshotsByNoteId,
            managerLanguageId = managerLanguageId
        )
        return G2paJapaneseNoteWriteRequestBuilder.build(processingPlan)
    }

    /**
     * Applies one prepared Japanese G2PA batch to the app-owned Note store
     * and returns the corresponding immutable project value. No VSM pointer
     * or native setter is called by this local-state path.
     */
    fun applyJapaneseNoteWriteRequestsToProject(
        batch: G2paJapaneseNoteWriteBatch,
        noteStateStore: G2paJapaneseNoteStateStore,
        project: VeaProject
    ): G2paJapaneseNoteProjectWriteCommit =
        noteStateStore.applyToProject(batch, project)

    /**
     * Plans the Japanese tail pass after a segment-application stage.
     *
     * The caller must supply fresh Note snapshots read after the segment
     * setters have run. Reusing the original cursor-chain snapshots would
     * miss lyric/phoneme/validity/language changes made by the first stage,
     * because native VSM runs this tail pass after those writes.
     */
    fun planJapaneseNasalTailUpdates(
        track: VeaTrack,
        cursorChain: G2paNoteCursorChain,
        segmentPlan: G2paBoundSyllableSegArrayApplicationPlan,
        postSegmentSnapshotsByNoteId: Map<String, G2paNoteSnapshot>,
        managerLanguageId: Int
    ): G2paBoundJapaneseNasalTailUpdatePlan {
        requireJapaneseManagerLanguageId(managerLanguageId)
        require(segmentPlan.partId == cursorChain.partId) {
            "The segment plan belongs to a different MidiPart."
        }
        require(segmentPlan.positionTick == cursorChain.positionTick) {
            "The segment plan belongs to a different posTick chain."
        }
        require(segmentPlan.cursorAdvance.cursorNoteCount == cursorChain.nodes.size) {
            "The segment plan belongs to a different cursor-chain size."
        }
        require(
            cursorChain.noteIdAt(segmentPlan.cursorAdvance.startCursorIndex) ==
                segmentPlan.startNoteId
        ) {
            "The segment plan's starting Note does not match the supplied chain."
        }
        require(postSegmentSnapshotsByNoteId.keys == cursorChain.nodes.map { it.noteId }.toSet()) {
            "Post-segment snapshots must cover exactly the supplied cursor-chain Notes."
        }

        val postSegmentChain = cursorChain.copy(
            nodes = cursorChain.nodes.map { node ->
                node.copy(snapshot = postSegmentSnapshotsByNoteId.getValue(node.noteId))
            }
        )
        return planJapaneseNasalTailUpdates(
            track = track,
            cursorChain = postSegmentChain,
            startCursorIndex = segmentPlan.cursorAdvance.startCursorIndex,
            consumedNoteCount = segmentPlan.cursorAdvance.consumedNoteCount,
            managerLanguageId = managerLanguageId
        )
    }

    private fun requireJapaneseManagerLanguageId(languageId: Int) {
        require(languageId == G2paJapaneseManagerContract.LANGUAGE_ID) {
            "The recovered Japanese G2PA manager uses language ID 0."
        }
    }

    override fun status(): EngineStatus {
        val vsmMessage = if (NativeVsmCallbackBridge.isLoaded) {
            "VSM callback bridge loaded (ABI 0x%08X, %d Hz transport). ".format(
                NativeVsmCallbackBridge.abiVersion,
                NativeVsmCallbackBridge.defaultSampleRate
            )
        } else {
            "VSM callback bridge is not loaded. "
        }

        val tensorMessage = if (NativeS5TensorBridge.isLoaded) {
            "S5 tensor layout bridge loaded (ABI 0x%08X). ".format(
                NativeS5TensorBridge.abiVersion
            )
        } else {
            "S5 tensor layout bridge is not loaded. "
        }

        val bridgeMessage = if (NativeG2pBridge.isLoaded) {
            "Android ARM64 JNI bridge loaded (ABI 0x%08X). Korean input canonicalization and a partial, " +
                "preview-only Korean phone mapping are available. Full Yamaha G2PA conversion and the " +
                "VOCALOID7 singing renderer are not implemented."
        } else {
            "Android ARM64 JNI bridge is not loaded. The Kotlin Korean phone preview remains available, " +
                "but full Yamaha G2PA conversion and the VOCALOID7 singing renderer are not implemented."
        }

        val g2paModeMessage = if (g2paVersionProvider != null) {
            "Megpoid V7 manifest-backed Japanese G2PA VoiceBank mode provider is bound. "
        } else {
            "Japanese G2PA VoiceBank mode provider is not bound. "
        }

        val message = g2paModeMessage + vsmMessage + tensorMessage + if (NativeG2pBridge.isLoaded) {
            bridgeMessage.format(NativeG2pBridge.abiVersion)
        } else {
            bridgeMessage
        }

        return EngineStatus(
            engineName = "VOCALOID AI (V6 / V7 target)",
            isAvailable = false,
            message = message
        )
    }

    /**
     * Converts the selected track's editable notes into the stable acoustic
     * renderer request format. This is also the entry point used by future
     * voicebank adapters; it does not synthesize audio by itself.
     */
    fun prepareRenderPlans(
        project: VeaProject,
        voicebank: VoicebankDescriptor,
        sampleRate: Int = VocalRenderPlanBuilder.DEFAULT_SAMPLE_RATE
    ): List<VocalRenderPlan> {
        val tracks = project.tracks.filter { track ->
            track.kind != "AUDIO" &&
                track.singerId == voicebank.id &&
                track.singerSourceUri == voicebank.sourceUri
        }
        require(tracks.isNotEmpty()) {
            "The project has no vocal track bound to ${voicebank.displayName}."
        }
        return tracks.map { track ->
            VocalRenderPlanBuilder.build(project, track, sampleRate)
        }
    }

    /**
     * Loads the package through the registry. Additional voicebank families can
     * be added by registering another VoicebankModelPackageLoader; the S5
     * Megpoid implementation does not become a hard-coded editor-wide format.
     */
    fun loadVoicebankModelPackage(voicebank: VoicebankDescriptor): VoicebankModelPackage =
        packageRegistry.load(voicebank)

    /**
     * Prepares the real Megpoid model weights and the portable note event
     * schedule. This creates reusable inference state only; it does not claim
     * to produce acoustic frames or PCM audio.
     */
    fun prepareMegpoidRuntime(
        project: VeaProject,
        voicebank: VoicebankDescriptor
    ): PreparedMegpoidRuntime {
        val plans = prepareRenderPlans(project, voicebank)
        require(plans.any { !it.isEmpty }) { "There are no notes to synthesize." }

        val modelPackage = loadVoicebankModelPackage(voicebank) as? S5VoicebankModelPackage
            ?: throw IllegalStateException("The selected voicebank loader did not return an S5 package.")

        val tracks = project.tracks.filter { track ->
            track.kind != "AUDIO" &&
                track.singerId == voicebank.id &&
                track.singerSourceUri == voicebank.sourceUri
        }
        val schedules = tracks.map { track ->
            VsmMidiInputScheduler.schedule(project, track)
        }

        val namedLayers = modelPackage.prepareNamedLayerParameters()
        val residualBlocks = modelPackage.prepareRuntimeBlocks()
        require(namedLayers.size == S5MegpoidNamedLayer.entries.size) {
            "Megpoid shared neural base graph did not provide all nine named layers."
        }
        require(residualBlocks.size == S5MegpoidRuntimeBlockFactoryKeys.BLOCK_ROWS *
            S5MegpoidRuntimeBlockFactoryKeys.BLOCK_COLUMNS) {
            "Megpoid runtime did not provide all eight residual blocks."
        }

        return PreparedMegpoidRuntime(
            modelPackage = modelPackage,
            namedLayerParameters = namedLayers,
            residualBlocks = residualBlocks,
            runtimeOptions = modelPackage.runtimeOptionsDescriptor,
            inputSchedules = schedules
        )
    }

    /**
     * Runs the installed Megpoid runtime's explicit-phone sequence stage.
     *
     * Each non-empty scheduled track receives its own sequence session, and
     * the loaded Dense/Temporal/Alternate/Residual graph produces model
     * sequence feature tensors. Input phoneme labels must already be present
     * on the project notes; this method does not run Yamaha G2PA or infer
     * phones from lyrics. The result is not a spectrum or PCM audio.
     */
    fun processExplicitPhoneSequences(
        project: VeaProject,
        voicebank: VoicebankDescriptor,
        descriptor: S5ApiDefaultPhoneFeatureDescriptor,
        epsilon: Float = S5MegpoidResidualBlockShape.DEFAULT_EPSILON
    ): List<PreparedMegpoidTrackSequenceOutput> {
        val runtime = prepareMegpoidRuntime(project, voicebank)
        return try {
            runtime.processExplicitPhoneSequenceSchedules(
                descriptor = descriptor,
                epsilon = epsilon
            )
        } finally {
            runtime.close()
        }
    }

    /**
     * Scans the installed Megpoid VTB2 model without materializing a giant
     * JSONObject tree or decoding unrelated tensors. The scanner reports the
     * opaque JSON key namespace and typed tensor-string count; parameter-to-
     * object mapping remains an explicit unresolved stage.
     */
    fun scanModelResources(
        voicebank: VoicebankDescriptor,
        targetTensorKeys: Set<String> = emptySet()
    ): List<S5ModelResourceScan> {
        require(voicebank.id == "ai_megpoid_v7" && voicebank.engineFamily == "VOCALOID7") {
            "This model scanner currently targets the bundled AI Megpoid V7 voicebank."
        }
        val directory = File(URI(voicebank.sourceUri))
        return S5ModelContainerScanner.scanMegpoidPackage(directory, targetTensorKeys)
    }

    /**
     * Loads and validates the shared nine-layer neural base graph from
     * VOCALOID7.vtmg. This is model-weight preparation only; the actual
     * forward operators and acoustic decoder still need execution ports.
     */
    fun loadSharedVtmgBaseGraph(voicebank: VoicebankDescriptor): S5VtmgBaseGraphWeights {
        require(voicebank.id == "ai_megpoid_v7" && voicebank.engineFamily == "VOCALOID7") {
            "The shared VTMG graph loader currently targets AI Megpoid V7."
        }
        val modelDirectory = File(URI(voicebank.sourceUri))
        return S5VtmgBaseGraphLoader.load(File(modelDirectory, "VOCALOID7.vtmg"))
    }

    override suspend fun render(
        project: VeaProject,
        voicebank: VoicebankDescriptor,
        output: OutputStream
    ) {
        val prepared = prepareMegpoidRuntime(project, voicebank)
        try {
            val scheduledNotes = prepared.scheduledNoteCount
            val blocks = prepared.residualBlocks.size
            val layers = prepared.namedLayerParameters.size

            throw UnsupportedOperationException(
                "AI Megpoid V7 preparation succeeded: five verified model members, " +
                    "$layers shared neural layers, $blocks compiled residual blocks, and " +
                    "$scheduledNotes note events scheduled on the 44.1 kHz / 256-sample input grid. " +
                    "The Android reference output stage now includes recovered descriptor geometry, " +
                    "frame/output window construction, inverse real FFT, and stateful overlap-add. " +
                    "It is not yet connected to a complete note/phoneme feature-conditioning path or " +
                    "the full neural forward pass that produces model spectra. The native FFT plan " +
                    "parity, sample-rate conversion, and verified PCM/WAV export boundary also remain " +
                    "incomplete. No audio was written."
            )
        } finally {
            prepared.close()
        }
    }
}
