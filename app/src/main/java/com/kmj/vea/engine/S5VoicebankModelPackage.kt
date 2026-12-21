package com.kmj.vea.engine

/**
 * A validated AI Megpoid V7 model set assembled from the singer-bank archive
 * and the shared VOCALOID7 model archive.
 *
 * The member hashes are checked against the hashes recorded by the supplied
 * AI Megpoid V7 manifest/catalog. A successful result means the five model
 * members were read, decoded and parsed into object trees; it does not mean
 * that neural inference or audio rendering is available.
 */
data class S5VoicebankModelPackage(
    override val voicebankId: String,
    val componentId: String,
    val models: S5ModelArchive
) : VoicebankModelPackage {
    override val engineFamily: String get() = "VOCALOID7"

    val singerModel: S5ModelArchiveMember
        get() = models.singerModel

    /**
     * Native primary-descriptor mode decoded from the VTB2 root's
     * model-mode property. AI Megpoid V7 resolves to mode 3 from its
     * hash-validated model value; the mode is not hard-coded here.
     */
    val nativeFrameModelMode: Int by lazy(
        LazyThreadSafetyMode.PUBLICATION
    ) {
        S5MegpoidFrameModelTreeSource.resolvePrimaryRenderMode(singerModel.tree)
    }

    /**
     * Exact phone-label -> native category-ID table selected from the same
     * mode-dependent model context used by the S5API render-state initializer.
     * This is separate from the editor-facing 14-group compatibility map.
     */
    val nativePhoneCategoryIndex: S5MegpoidNativePhoneCategoryIndex by lazy(
        LazyThreadSafetyMode.PUBLICATION
    ) {
        S5MegpoidNativePhoneCategoryIndex.fromSelectedModelContext(
            S5MegpoidFrameModelTreeSource.selectPrimaryDescriptorContext(
                modelTreeRoot = singerModel.tree,
                renderMode = nativeFrameModelMode
            )
        )
    }

    /**
     * Generic S5API frame-model object selected by the native primary
     * descriptor's mode-dependent context lookup. This is kept distinct
     * from the active VTB2 residual/sequence tensors and shared VTMG layers.
     */
    val nativeFrameModelTree: S5ModelObjectTree by lazy(
        LazyThreadSafetyMode.PUBLICATION
    ) {
        S5MegpoidFrameModelTreeSource.extractForPrimaryDescriptor(
            modelTreeRoot = singerModel.tree,
            renderMode = nativeFrameModelMode
        )
    }

    /** Parsed schema for the native descriptor's always-initialized +0x3E8 frame child. */
    val nativeFrameModelTreeIndex: S5ApiFrameModelTreeIndex by lazy(
        LazyThreadSafetyMode.PUBLICATION
    ) {
        S5ApiFrameModelTreeIndex.from(nativeFrameModelTree)
    }

    /** Branch-indexed hidden/final projection tables used by FUN_180077520. */
    val nativeFrameProjectionModelTreeIndex: S5ApiFrameProjectionModelTreeIndex by lazy(
        LazyThreadSafetyMode.PUBLICATION
    ) {
        S5ApiFrameProjectionModelTreeIndex.from(nativeFrameModelTree)
    }

    /** Native matrix dimensions and operator counts for the selected frame model. */
    val nativeFrameModelGeometry: S5ApiFrameModelNativeGeometry by lazy(
        LazyThreadSafetyMode.PUBLICATION
    ) {
        S5ApiFrameModelNativeGeometry.from(nativeFrameModelTree)
    }

    /** Exact circular-history ring dimensions for all nine native frame stages. */
    val nativeFrameModelHistoryLayout: S5ApiFrameHistoryWorkspaceLayout by lazy(
        LazyThreadSafetyMode.PUBLICATION
    ) {
        nativeFrameModelGeometry.createHistoryWorkspaceLayout()
    }

    /**
     * Builds the event-owned phone rows plus the four native timing/control
     * scalars and validates the resulting width against the selected frame
     * model's 418-feature initial input ring.
     */
    fun buildNativeTimedPhoneFrameInputs(
        eventFeatures: S5ApiDefaultPhoneFeatureMatrix,
        frameAlignment: S5ApiTimedPhoneFrameAlignment
    ): S5ApiFrameAlignedPhoneFeatureMatrix {
        require(eventFeatures.rowWidth == nativeFrameModelGeometry.timedPhoneEventFeatureWidth) {
            "AI Megpoid timed-phone event rows must contain " +
                "${nativeFrameModelGeometry.timedPhoneEventFeatureWidth} features; " +
                "got ${eventFeatures.rowWidth}."
        }
        val prepared = S5ApiFrameAlignedPhoneFeatureMatrixBuilder
            .buildWithNativeTimingControlSuffix(
                eventFeatures = eventFeatures,
                frameAlignment = frameAlignment
            )
        require(prepared.featureWidth == nativeFrameModelHistoryLayout.ringSpecs[0].elementCount) {
            "Native timed-phone input width does not match the selected frame model's input ring."
        }
        return prepared
    }

    /**
     * Builds complete AI Megpoid timed-phone model input from explicit,
     * already aligned phone events. The same model-native category resolver
     * drives both the one-hot event rows and the frame-control gate.
     *
     * This does not infer phones from lyrics or run Yamaha G2PA. Callers must
     * provide the phone labels and intervals. A label such as N\ is retained
     * in the event payload while native lookup applies its recovered filtering.
     */
    fun buildNativeTimedPhoneFrameInputs(
        sourceEvents: List<VsmPhoneEvent>,
        descriptor: S5ApiDefaultPhoneFeatureDescriptor,
        eventControlForCategories2To13: Float
    ): S5ApiFrameAlignedPhoneFeatureMatrix {
        // The descriptor and category IDs must describe the same selected
        // native phone map. A width mismatch would shift every one-hot segment
        // even when the final flat row accidentally had the expected length.
        nativePhoneCategoryIndex.requireCategoryWidthMatches(descriptor.categoryWidthAt10)

        val features = VsmAlignedPhoneFeaturePreparer.prepareWithNativeCategoryIndex(
            source = sourceEvents,
            minimumPhoneSeconds = descriptor.minimumPhoneSecondsAt14,
            maximumPhoneSeconds = descriptor.maximumPhoneSecondsAt18,
            nativeCategoryIndex = nativePhoneCategoryIndex
        )
        require(features.isNotEmpty()) {
            "AI Megpoid timed-phone input requires at least one retained phone event."
        }

        val eventFeatures = S5ApiDefaultPhoneFeatureMatrixBuilder.build(
            features = features,
            layout = descriptor.requireDefaultMode0()
        )
        val frameAlignment = S5ApiTimedPhoneFrameAligner.align(
            events = features.map { it.event },
            descriptor = descriptor,
            eventControlForCategories2To13 = eventControlForCategories2To13,
            nativeCategoryIndex = nativePhoneCategoryIndex
        )
        return buildNativeTimedPhoneFrameInputs(eventFeatures, frameAlignment)
    }

    /**
     * Decodes the actual initial, stage-inner and stage-terminal BlockMatrix
     * weights from the selected native frame object. Bias payloads remain
     * indexed separately and are not applied by this preparation step.
     */
    fun prepareNativeFrameOperatorBanks(
        storagePrecision: S5ApiBlockMatrixStoragePrecision =
            S5ApiBlockMatrixStoragePrecision.FLOAT32,
        float16Encoder: S5ApiBlockMatrixFloat16Encoder? = null,
        tensorDecoder: S5TypedTensorDecoder = NativeS5TypedTensorDecoder
    ): S5ApiFrameModelOperatorBanks =
        S5ApiFrameModelOperatorBankPreparer.prepare(
            modelTree = nativeFrameModelTreeIndex,
            geometry = nativeFrameModelGeometry,
            storagePrecision = storagePrecision,
            float16Encoder = float16Encoder,
            tensorDecoder = tensorDecoder
        )

    /**
     * Builds the actual model-backed FUN_180077520 stack for one native branch.
     *
     * Hidden activation, clamp and final-tanh switches are explicit runtime
     * state inputs. They are not guessed from the selected model-context mode.
     */
    fun prepareNativeFrameProjectionStack(
        branchIndex: Int = 0,
        hiddenActivation: S5ApiFrameHiddenActivation,
        clampLeakyReluToFour: Boolean,
        finalTanhEnabled: Boolean,
        storagePrecision: S5ApiBlockMatrixStoragePrecision =
            S5ApiBlockMatrixStoragePrecision.FLOAT32,
        float16Encoder: S5ApiBlockMatrixFloat16Encoder? = null,
        tensorDecoder: S5TypedTensorDecoder = NativeS5TypedTensorDecoder,
        float16KernelContext: S5ApiBlockMatrix16KernelContext =
            S5ApiBlockMatrixPortableKernels.float16Context(),
        float32KernelContext: S5ApiBlockMatrix32KernelContext =
            S5ApiBlockMatrixPortableKernels.float32Context()
    ): S5ApiFrameProjectionStack =
        S5ApiFrameProjectionStackLoader.load(
            modelIndex = nativeFrameProjectionModelTreeIndex,
            branchIndex = branchIndex,
            hiddenActivation = hiddenActivation,
            clampLeakyReluToFour = clampLeakyReluToFour,
            finalTanhEnabled = finalTanhEnabled,
            storagePrecision = storagePrecision,
            float16Encoder = float16Encoder,
            tensorDecoder = tensorDecoder,
            float16KernelContext = float16KernelContext,
            float32KernelContext = float32KernelContext
        )

    /**
     * Creates a fully model-backed generic frame session including its native
     * branch projection. The activation flags remain explicit because their
     * runtime state fields have not been bound to VTB2 configuration values.
     */
    fun createNativeFrameModelSessionWithProjection(
        nativeTerminalMode: Int,
        hiddenActivation: S5ApiFrameHiddenActivation,
        clampLeakyReluToFour: Boolean,
        finalTanhEnabled: Boolean,
        branchIndex: Int = 0,
        /**
         * Required when the selected native frame tree enables its optional
         * pre-stage projection. The prefix width belongs to the active render
         * context, so it must be supplied rather than inferred from VTB2 tensors.
         */
        preStagePrefixFeatureCount: Int? = null,
        storagePrecision: S5ApiBlockMatrixStoragePrecision =
            S5ApiBlockMatrixStoragePrecision.FLOAT32,
        float16Encoder: S5ApiBlockMatrixFloat16Encoder? = null,
        tensorDecoder: S5TypedTensorDecoder = NativeS5TypedTensorDecoder,
        float16KernelContext: S5ApiBlockMatrix16KernelContext =
            S5ApiBlockMatrixPortableKernels.float16Context(),
        float32KernelContext: S5ApiBlockMatrix32KernelContext =
            S5ApiBlockMatrixPortableKernels.float32Context()
    ): S5ApiFrameModelFrameSession {
        val projectionStack = prepareNativeFrameProjectionStack(
            branchIndex = branchIndex,
            hiddenActivation = hiddenActivation,
            clampLeakyReluToFour = clampLeakyReluToFour,
            finalTanhEnabled = finalTanhEnabled,
            storagePrecision = storagePrecision,
            float16Encoder = float16Encoder,
            tensorDecoder = tensorDecoder,
            float16KernelContext = float16KernelContext,
            float32KernelContext = float32KernelContext
        )
        return createNativeFrameModelSession(
            nativeTerminalMode = nativeTerminalMode,
            preStagePrefixFeatureCount = preStagePrefixFeatureCount,
            storagePrecision = storagePrecision,
            float16Encoder = float16Encoder,
            tensorDecoder = tensorDecoder,
            float16KernelContext = float16KernelContext,
            float32KernelContext = float32KernelContext,
            projectionStack = projectionStack
        )
    }

    /**
     * Creates a persistent frame session from the selected AI Megpoid model.
     *
     * [nativeTerminalMode] belongs to the active frame-state descriptor and
     * determines terminal BlockMatrix +0x28/+0x30 dispatch. It is deliberately
     * explicit and is not substituted with [nativeFrameModelMode], which only
     * selects the model-context subtree.
     *
     * This session executes the generic S5API frame-feature graph. Its 128-wide
     * terminal output is not yet an audio waveform or final acoustic spectrum.
     */
    fun createNativeFrameModelSession(
        nativeTerminalMode: Int,
        /**
         * Caller-owned prefix width for the optional frame pre-stage projection.
         * Null is valid only when the selected model disables that pre-stage.
         */
        preStagePrefixFeatureCount: Int? = null,
        storagePrecision: S5ApiBlockMatrixStoragePrecision =
            S5ApiBlockMatrixStoragePrecision.FLOAT32,
        float16Encoder: S5ApiBlockMatrixFloat16Encoder? = null,
        tensorDecoder: S5TypedTensorDecoder = NativeS5TypedTensorDecoder,
        float16KernelContext: S5ApiBlockMatrix16KernelContext =
            S5ApiBlockMatrixPortableKernels.float16Context(),
        float32KernelContext: S5ApiBlockMatrix32KernelContext =
            S5ApiBlockMatrixPortableKernels.float32Context(),
        projectionStack: S5ApiFrameProjectionStack? = null
    ): S5ApiFrameModelFrameSession {
        val banks = prepareNativeFrameOperatorBanks(
            storagePrecision = storagePrecision,
            float16Encoder = float16Encoder,
            tensorDecoder = tensorDecoder
        )
        val initialOperators = banks.createInitialOperators(
            float16KernelContext = float16KernelContext,
            float32KernelContext = float32KernelContext
        )
        val stagePlans = banks.createRuntimePlans(
            nativeTerminalMode = nativeTerminalMode,
            float16KernelContext = float16KernelContext,
            float32KernelContext = float32KernelContext
        )
        return S5ApiFrameModelFrameSession.create(
            modelTree = nativeFrameModelTreeIndex,
            layout = nativeFrameModelHistoryLayout,
            stagePlans = stagePlans,
            storagePrecision = storagePrecision,
            preStagePrefixFeatureCount = preStagePrefixFeatureCount,
            float16Encoder = float16Encoder,
            tensorDecoder = tensorDecoder,
            float16KernelContext = float16KernelContext,
            float32KernelContext = float32KernelContext,
            projectionStack = projectionStack,
            preparedInitialOperators = initialOperators
        )
    }

    val modelMemberCount: Int
        get() = models.members.size

    /**
     * Lazily indexes the fixed S5API model-block tensor references contained
     * in AI_Megpoid.vtb2. Values remain encoded until explicitly requested.
     */
    val modelBlockTensorIndex: S5MegpoidBlockTensorIndex by lazy(LazyThreadSafetyMode.PUBLICATION) {
        S5MegpoidBlockTensorIndex.build(singerModel.tree)
    }

    /**
     * The exact nested VTB2 object selected by the high-level S5API
     * render-state initializer before it constructs residual-block records.
     * This is a model-data view, not an executable renderer.
     */
    val residualRuntimeConfigTree: S5ModelObjectTree by lazy(
        LazyThreadSafetyMode.PUBLICATION
    ) {
        singerModel.tree.subtreeAtPath(
            S5MegpoidRuntimeModelPath.MODEL_CONTEXT_KEY,
            S5MegpoidRuntimeModelPath.RESIDUAL_RUNTIME_CONFIG_KEY
        ) ?: throw IllegalStateException(
            "AI_Megpoid.vtb2 is missing the S5API residual runtime configuration path."
        )
    }

    /**
     * The sibling runtime-options object selected by FUN_1800ced10 from the
     * same native-selected configuration node. Its hashed members populate
     * scalar/flag fields in the native runtime descriptor.
     */
    val runtimeOptionsTree: S5ModelObjectTree by lazy(
        LazyThreadSafetyMode.PUBLICATION
    ) {
        residualRuntimeConfigTree.subtreeAtPath(
            S5MegpoidRuntimeModelPath.RUNTIME_OPTIONS_KEY
        ) ?: throw IllegalStateException(
            "AI_Megpoid.vtb2 is missing the S5API runtime-options object."
        )
    }

    /** Scalar render-context options read from the exact native-selected VTB2 object. */
    val runtimeOptionsDescriptor: S5MegpoidRuntimeOptionsDescriptor by lazy(
        LazyThreadSafetyMode.PUBLICATION
    ) {
        S5MegpoidRuntimeOptionsDescriptor.from(runtimeOptionsTree)
    }

    /**
     * Model-owned inputs to the native conditional excitation-FFT gate.
     * Mutable file/debug flags are intentionally not included here.
     */
    internal val nativeFftGateModelOptions: S5MegpoidNativeFftGateModelOptions by lazy(
        LazyThreadSafetyMode.PUBLICATION
    ) {
        S5MegpoidNativeFftGateModelOptions.fromRuntimeOptionsTree(runtimeOptionsTree)
    }

    /**
     * Complete gate state for the ordinary Android Megpoid setup path.
     * The app does not expose golden-data environment overrides or a root
     * output-file path; callers that add those controls must supply an
     * explicit S5MegpoidNativeFftGateState instead.
     */
    internal val nativeFftGateState: S5MegpoidNativeFftGateState by lazy(
        LazyThreadSafetyMode.PUBLICATION
    ) {
        S5MegpoidNativeFftGateState.normalMegpoidDefault(nativeFftGateModelOptions)
    }

    /**
     * Native frame-pitch clamp reconstructed from the top-level VTB2
     * pitch_range object. For the supplied AI Megpoid package this resolves
     * to approximately 240.05..880 Hz; absent overrides use the 150..880 Hz
     * S5API constructor defaults.
     */
    internal val framePitchBounds: S5MegpoidFramePitchBounds by lazy(
        LazyThreadSafetyMode.PUBLICATION
    ) {
        S5MegpoidFramePitchBounds.fromModelTree(singerModel.tree)
    }

    /**
     * Exact VTB2 tensors used by the pre-residual dense and global-normalization operators.
     */
    val preResidualTensorIndex: S5MegpoidPreResidualTensorIndex by lazy(
        LazyThreadSafetyMode.PUBLICATION
    ) {
        S5MegpoidPreResidualTensorIndex.build(residualRuntimeConfigTree)
    }

    /**
     * Optional carrier Dense tensors. AI Megpoid V7's selected runtime
     * options enable carrier fusion, so its exact two model tensor records
     * are indexed from the selected residual configuration subtree.
     *
     * The references retain native metadata/data pairs; they are not yet
     * reinterpreted as a conventional Dense matrix.
     */
    val carrierFusionTensorIndex: S5MegpoidCarrierFusionTensorIndex? by lazy(
        LazyThreadSafetyMode.PUBLICATION
    ) {
        if (runtimeOptionsDescriptor.carrierFusionEnabled) {
            S5MegpoidCarrierFusionTensorIndex.build(residualRuntimeConfigTree)
        } else {
            null
        }
    }

    fun requireCarrierFusionTensorIndex(): S5MegpoidCarrierFusionTensorIndex =
        carrierFusionTensorIndex ?: throw IllegalStateException(
            "Carrier fusion is disabled in the selected AI Megpoid runtime options."
        )

    /**
     * Native-decoded active carrier parameters are shared across render chunks.
     * The source matrix and control vectors are model constants, not per-frame
     * values; cache them after the first validated decode.
     */
    val activeCarrierFusionParameters: S5MegpoidCarrierFusionActiveParameters by lazy(
        LazyThreadSafetyMode.PUBLICATION
    ) {
        buildCarrierFusionActiveParameters(NativeS5TypedTensorDecoder)
    }

    /** Builds the optional carrier Dense layer using the recovered 2-output matrix contract. */
    fun prepareCarrierFusionFallbackDenseProjection(
        tensorDecoder: S5TypedTensorDecoder = NativeS5TypedTensorDecoder
    ): S5MegpoidDenseProjection =
        requireCarrierFusionTensorIndex().buildFallbackDenseProjection(tensorDecoder)

    /**
     * Compiles the active carrier source matrix and control vectors from
     * VTB2. The +0xD60 Dense descriptor supplies W/b; the shared [32]-element
     * normalization scale/bias supply the two conditioning vectors.
     */
    fun prepareCarrierFusionActiveParameters(
        tensorDecoder: S5TypedTensorDecoder = NativeS5TypedTensorDecoder
    ): S5MegpoidCarrierFusionActiveParameters =
        if (tensorDecoder === NativeS5TypedTensorDecoder) {
            activeCarrierFusionParameters
        } else {
            buildCarrierFusionActiveParameters(tensorDecoder)
        }

    private fun buildCarrierFusionActiveParameters(
        tensorDecoder: S5TypedTensorDecoder
    ): S5MegpoidCarrierFusionActiveParameters {
        val carrierTensors = requireCarrierFusionTensorIndex()
        val outputHeadTensors = postResidualFallbackTensorIndex
        return S5MegpoidCarrierFusionActiveParameters.build(
            carrierTensors = carrierTensors,
            normalizationScale = outputHeadTensors.normalizationScale.decodeFloatArray(tensorDecoder),
            normalizationBias = outputHeadTensors.normalizationBias.decodeFloatArray(tensorDecoder),
            tensorDecoder = tensorDecoder
        )
    }

    /**
     * Creates carrier Dense and circular-spectrum history buffers from
     * render-context counts supplied by the active render session.
     *
     * carrierPositions maps to the native count read through root +0x18.
     * The two history contributions map to root words +0x181 / +0x182.
     * Spectrum bins are taken from the selected model runtime options.
     */
    fun createCarrierFusionWorkspace(
        carrierPositions: Int,
        historySlotsFromRoot181: Int,
        historySlotsFromRoot182: Int
    ): S5MegpoidCarrierFusionWorkspace {
        require(runtimeOptionsDescriptor.carrierFusionEnabled) {
            "Carrier fusion is disabled by the selected AI Megpoid runtime options."
        }
        // The active carrier-fusion path uses a runtime-generated 2xK
        // source matrix at root +0x15E. The VTB2 +0xD60 Dense projection
        // is only the native fallback when the dynamic source path is absent.
        val inputFeatures = requireCarrierFusionTensorIndex().resolveDenseDimensions().inputFeatures
        val geometry = S5MegpoidCarrierFusionBufferGeometry(
            inputFeatures = inputFeatures,
            carrierPositions = carrierPositions,
            spectrumBins = runtimeOptionsDescriptor.buildSpectrumOutputShape().complexBinCount,
            historySlotsFromRoot181 = historySlotsFromRoot181,
            historySlotsFromRoot182 = historySlotsFromRoot182
        )
        return S5MegpoidCarrierFusionWorkspace(geometry)
    }

    /**
     * Shared VTB2 normalizer/Dense source tensors used by the direct fallback
     * descriptors (+0xC4/+0xCE) and by the active multipart folded buffers
     * (+0x150/+0x154/+0x158). The runtime entry points keep those two paths
     * separate even though the source tensors are shared.
     */
    val postResidualFallbackTensorIndex: S5MegpoidPostResidualFallbackTensorIndex by lazy(
        LazyThreadSafetyMode.PUBLICATION
    ) {
        S5MegpoidPostResidualFallbackTensorIndex.build(residualRuntimeConfigTree)
    }

    /** Builds the fallback head only when the native D00/D01 branch selects it. */
    fun preparePostResidualFallbackStage(
        tensorDecoder: S5TypedTensorDecoder = NativeS5TypedTensorDecoder
    ): S5MegpoidPostResidualFallbackStage {
        check(!runtimeOptionsDescriptor.usesMultiPartOutputHead) {
            "The selected AI Megpoid options use the multi-part output head, not the fallback Dense head."
        }
        return postResidualFallbackTensorIndex.buildStage(tensorDecoder)
    }

    /**
     * Builds the active D00*2 output projection from the shared VTB2
     * normalizer/Dense tensors. Unlike preparePostResidualFallbackStage(),
     * this creates the folded +0x150/+0x154/+0x158 buffers used by the
     * active multi-part branch in FUN_1800c7ad0.
     */
    /** Model-constant active output projection, decoded and folded once per package. */
    val activeMultipartProjectionStage: S5MegpoidActiveMultipartProjectionStage by lazy(
        LazyThreadSafetyMode.PUBLICATION
    ) {
        buildActiveMultipartProjectionStage(NativeS5TypedTensorDecoder)
    }

    fun prepareActiveMultipartProjectionStage(
        tensorDecoder: S5TypedTensorDecoder = NativeS5TypedTensorDecoder
    ): S5MegpoidActiveMultipartProjectionStage {
        check(runtimeOptionsDescriptor.usesMultiPartOutputHead) {
            "The selected AI Megpoid options do not enable the active multipart head."
        }
        return if (tensorDecoder === NativeS5TypedTensorDecoder) {
            activeMultipartProjectionStage
        } else {
            buildActiveMultipartProjectionStage(tensorDecoder)
        }
    }

    private fun buildActiveMultipartProjectionStage(
        tensorDecoder: S5TypedTensorDecoder
    ): S5MegpoidActiveMultipartProjectionStage {
        val stage = postResidualFallbackTensorIndex.buildActiveMultipartProjectionStage(tensorDecoder)
        require(stage.inputFeatures == 32 &&
            stage.outputFeatures == runtimeOptionsDescriptor.postResidualHeadFeatureWidth) {
            "Active multipart projection dimensions do not match the selected Megpoid model options."
        }
        return stage
    }

    /** Exact sequence-indexed Temporal/Banked factory tables populated by FUN_1800ced10. */
    val sequenceOperatorTensorIndex: S5MegpoidSequenceOperatorTensorIndex by lazy(
        LazyThreadSafetyMode.PUBLICATION
    ) {
        S5MegpoidSequenceOperatorTensorIndex.build(residualRuntimeConfigTree)
    }

    /**
     * Decoded AI Megpoid V7 Alternate transition tensor parameters. The
     * corresponding FUN_1800c72d0 scalar operator is implemented by
     * S5MegpoidAlternateTemporalProjection. This property preserves the
     * decoded VTB2 float-vector order and does not apply the separate Banked
     * reverse-transition packing.
     */
    val preparedAlternateTransitionParameters: List<S5MegpoidPreparedAlternateTransition> by lazy(
        LazyThreadSafetyMode.PUBLICATION
    ) {
        sequenceOperatorTensorIndex.decodeMegpoidV7AlternateTransitionSet()
    }

    fun prepareAlternateTransitionParameters(
        tensorDecoder: S5TypedTensorDecoder = NativeS5TypedTensorDecoder
    ): List<S5MegpoidPreparedAlternateTransition> =
        if (tensorDecoder === NativeS5TypedTensorDecoder) {
            preparedAlternateTransitionParameters
        } else {
            sequenceOperatorTensorIndex.decodeMegpoidV7AlternateTransitionSet(tensorDecoder)
        }

    /**
     * Lazily indexes the eight FUN_1800ced10 model-property families for
     * the four-by-two block grid, scoped to the exact subtree selected by
     * the high-level native initializer.
     */
    val runtimeBlockTensorIndex: S5MegpoidRuntimeBlockTensorIndex by lazy(
        LazyThreadSafetyMode.PUBLICATION
    ) {
        S5MegpoidRuntimeBlockTensorIndex.build(
            residualRuntimeConfigTree,
            S5MegpoidRuntimeBlockFactoryKeys.ALL
        )
    }

    /**
     * Decodes and assembles the eight runtime residual-block parameter sets
     * (4 rows x 2 columns) from AI_Megpoid.vtb2.
     *
     * This prepares reusable block weights only. Audio chunk length is not
     * part of the stored model parameters; it is validated when a block is
     * executed with a concrete history window. S5API's stateful history/ring
     * operator FUN_1800c67e0 and the full singing renderer remain separate.
     */
    fun prepareRuntimeBlocks(
        tensorDecoder: S5TypedTensorDecoder = NativeS5TypedTensorDecoder
    ): List<S5MegpoidCompiledRuntimeBlock> = buildList {
        for (row in 0 until S5MegpoidRuntimeBlockFactoryKeys.BLOCK_ROWS) {
            for (column in 0 until S5MegpoidRuntimeBlockFactoryKeys.BLOCK_COLUMNS) {
                add(
                    S5MegpoidRuntimeBlockAssembler.compile(
                        index = runtimeBlockTensorIndex,
                        row = row,
                        column = column,
                        tensorDecoder = tensorDecoder
                    )
                )
            }
        }
    }

    /**
     * Creates a stateful executor from the eight compiled AI_Megpoid.vtb2
     * residual blocks. Keep the returned instance across sequential chunks;
     * call resetHistory() when starting a new utterance.
     */
    fun createResidualBlockExecutor(
        tensorDecoder: S5TypedTensorDecoder = NativeS5TypedTensorDecoder,
        firstInputWorkspace: S5MegpoidWorkspaceSlot = S5MegpoidWorkspaceSlot.FIRST
    ): S5MegpoidResidualBlockExecutor =
        S5MegpoidResidualBlockExecutor.fromCompiledBlocks(
            blocks = prepareRuntimeBlocks(tensorDecoder),
            firstInputWorkspace = firstInputWorkspace
        )

    fun prepareTemporalProjection(
        sequenceIndex: Int,
        inputFeatures: Int,
        outputFeatures: Int,
        kernelSize: Int,
        biasEnabled: Boolean,
        tensorDecoder: S5TypedTensorDecoder = NativeS5TypedTensorDecoder
    ): S5MegpoidTemporalStridedConvolution =
        sequenceOperatorTensorIndex.buildTemporalProjection(
            sequenceIndex, inputFeatures, outputFeatures, kernelSize, biasEnabled, tensorDecoder
        )

    fun prepareBankedLinearProjection(
        sequenceIndex: Int,
        inputFeatures: Int,
        outputFeatures: Int,
        banks: Int,
        biasEnabled: Boolean,
        tensorDecoder: S5TypedTensorDecoder = NativeS5TypedTensorDecoder
    ): S5MegpoidBankedLinearProjection =
        sequenceOperatorTensorIndex.buildBankedLinearProjection(
            sequenceIndex, inputFeatures, outputFeatures, banks, biasEnabled, tensorDecoder
        )

    fun alternateTransitionTensors(
        sequenceIndex: Int
    ): S5MegpoidAlternateTransitionTensorPair? =
        sequenceOperatorTensorIndex.alternateTransitionPairOrNull(sequenceIndex)

    /**
     * Builds one concrete model-backed FUN_1800c72d0 operator from the exact
     * VTB2 Alternate weight/bias pair. Weight values are passed to the
     * [output][input][tap] GEMM contract without Banked-axis packing.
     */
    fun prepareAlternateTemporalProjection(
        sequenceIndex: Int,
        channels: Int = 32,
        tensorDecoder: S5TypedTensorDecoder = NativeS5TypedTensorDecoder
    ): S5MegpoidAlternateTemporalProjection =
        sequenceOperatorTensorIndex.buildMegpoidV7AlternateTemporalProjection(
            index = sequenceIndex,
            channels = channels,
            tensorDecoder = tensorDecoder
        )

    /**
     * Builds Dense -> three forward Temporal transitions -> native reverse
     * residual path: Residual[3], then Banked[0]/Residual[2],
     * Banked[1]/Residual[1], Banked[2]/Residual[0].
     * Feature dimensions, kernel sizes, bank counts and bias flags come from
     * the active render descriptor.
     */
    /**
     * Builds the actual AI Megpoid V7 reverse branch selected by model flag +0x59.
     *
     * The supplied VTB2 stores three Temporal and three Alternate [32,32,3,1]
     * matrices plus [32] biases. Dense dimensions are derived from the selected
     * model tensors; no standard Banked tensors are assumed.
     */
    fun createMegpoidV7AlternateSequenceTransitionPipeline(
        tensorDecoder: S5TypedTensorDecoder = NativeS5TypedTensorDecoder,
        firstInputWorkspace: S5MegpoidWorkspaceSlot = S5MegpoidWorkspaceSlot.FIRST,
        compiledResidualBlocks: List<S5MegpoidCompiledRuntimeBlock>? = null
    ): S5MegpoidAlternateSequenceTransitionPipeline {
        runtimeOptionsDescriptor.requireMegpoidV7BlockGrid()
        require(runtimeOptionsDescriptor.reverseTransitionMode ==
            S5MegpoidReverseTransitionMode.ALTERNATE) {
            "AI Megpoid V7 model options do not select the Alternate reverse-transition branch."
        }

        val denseDimensions = preResidualTensorIndex.resolveDenseProjectionDimensionsFromModel()
        val dense = preparePreResidualDenseNormalizationStageFromModel(tensorDecoder)
        val residualExecutor = if (compiledResidualBlocks == null) {
            createResidualBlockExecutor(tensorDecoder, firstInputWorkspace)
        } else {
            require(compiledResidualBlocks.size ==
                S5MegpoidRuntimeBlockFactoryKeys.BLOCK_ROWS *
                S5MegpoidRuntimeBlockFactoryKeys.BLOCK_COLUMNS) {
                "The supplied compiled residual block set must contain all eight model blocks."
            }
            S5MegpoidResidualBlockExecutor.fromCompiledBlocks(
                blocks = compiledResidualBlocks,
                firstInputWorkspace = firstInputWorkspace
            )
        }
        val channels = residualExecutor.channels
        require(channels == 32) {
            "AI Megpoid V7 residual channel width must be 32."
        }
        require(denseDimensions.outputFeatures == channels) {
            "Dense output width ${denseDimensions.outputFeatures} does not match residual channels $channels."
        }

        // Validate the complete VTB2 family inventory before decoding any
        // transition weights. This rejects partial/mixed configurations and
        // prevents the absent standard Banked family from being substituted.
        val transitionInventory =
            sequenceOperatorTensorIndex.requireMegpoidV7AlternateSequenceTransitionInventory(
                channels = channels,
                kernelWidth = 3,
                transitionCount = runtimeOptionsDescriptor.temporalTransitionCount
            )

        val temporalStages = transitionInventory.transitions.map { transition ->
            S5MegpoidTemporalStridedConvolution(
                inputFeatures = channels,
                outputFeatures = channels,
                kernelSize = transitionInventory.kernelWidth,
                weights = transition.temporalWeights.decodeFloatArray(tensorDecoder),
                bias = transition.temporalBias.decodeFloatArray(tensorDecoder)
            )
        }

        val alternateStages = transitionInventory.transitions.map { transition ->
            S5MegpoidAlternateTemporalProjection(
                inputFeatures = channels,
                outputFeatures = channels,
                weights = transition.alternateWeights.decodeFloatArray(tensorDecoder),
                bias = transition.alternateBias.decodeFloatArray(tensorDecoder)
            )
        }

        return S5MegpoidAlternateSequenceTransitionPipeline.fromModelStages(
            denseStage = dense,
            temporalStages = temporalStages,
            alternateStages = alternateStages,
            residualExecutor = residualExecutor
        )
    }

    fun createSequenceTransitionPipeline(
        denseInputFeatures: Int,
        denseOutputFeatures: Int,
        temporalOutputFeatures: IntArray,
        temporalKernelSizes: IntArray,
        temporalBiasEnabled: BooleanArray,
        bankCounts: IntArray,
        bankedBiasEnabled: BooleanArray,
        tensorDecoder: S5TypedTensorDecoder = NativeS5TypedTensorDecoder,
        firstInputWorkspace: S5MegpoidWorkspaceSlot = S5MegpoidWorkspaceSlot.FIRST
    ): S5MegpoidSequenceTransitionPipeline {
        runtimeOptionsDescriptor.requireMegpoidV7BlockGrid()
        require(runtimeOptionsDescriptor.reverseTransitionMode ==
            S5MegpoidReverseTransitionMode.STANDARD_BANKED) {
            "This model selects the Alternate reverse-transition path. " +
                "Use createMegpoidV7AlternateSequenceTransitionPipeline() instead of the standard Banked builder."
        }
        val transitionCount = runtimeOptionsDescriptor.temporalTransitionCount
        require(
            temporalOutputFeatures.size == transitionCount &&
                temporalKernelSizes.size == transitionCount &&
                temporalBiasEnabled.size == transitionCount &&
                bankCounts.size == transitionCount &&
                bankedBiasEnabled.size == transitionCount
        ) {
            "Runtime options require " + transitionCount +
                " Temporal and Banked descriptor entries for this model."
        }

        val dense = preparePreResidualDenseNormalizationStage(
            denseInputFeatures, denseOutputFeatures, tensorDecoder
        )
        var temporalInputFeatures = denseOutputFeatures
        val temporalStages = buildList {
            for (index in 0 until transitionCount) {
                val outputFeatures = temporalOutputFeatures[index]
                add(
                    prepareTemporalProjection(
                        sequenceIndex = index,
                        inputFeatures = temporalInputFeatures,
                        outputFeatures = outputFeatures,
                        kernelSize = temporalKernelSizes[index],
                        biasEnabled = temporalBiasEnabled[index],
                        tensorDecoder = tensorDecoder
                    )
                )
                temporalInputFeatures = outputFeatures
            }
        }

        val residualExecutor = createResidualBlockExecutor(
            tensorDecoder = tensorDecoder,
            firstInputWorkspace = firstInputWorkspace
        )
        val residualChannels = residualExecutor.channels
        val bankedStages = buildList {
            for (index in 0 until transitionCount) {
                val inputFeatures = residualChannels
                add(
                    prepareBankedLinearProjection(
                        sequenceIndex = index,
                        inputFeatures = inputFeatures,
                        outputFeatures = residualChannels,
                        banks = bankCounts[index],
                        biasEnabled = bankedBiasEnabled[index],
                        tensorDecoder = tensorDecoder
                    )
                )
            }
        }

        return S5MegpoidSequenceTransitionPipeline.fromModelStages(
            denseStage = dense,
            temporalStages = temporalStages,
            bankedStages = bankedStages,
            residualExecutor = residualExecutor
        )
    }

    fun prepareSequenceProjectionStage(
        sequenceIndex: Int,
        denseInputFeatures: Int,
        denseOutputFeatures: Int,
        temporalOutputFeatures: Int,
        temporalKernelSize: Int,
        temporalBiasEnabled: Boolean,
        tensorDecoder: S5TypedTensorDecoder = NativeS5TypedTensorDecoder
    ): S5MegpoidSequenceProjectionStage {
        val dense = preparePreResidualDenseNormalizationStage(
            denseInputFeatures, denseOutputFeatures, tensorDecoder
        )
        val temporal = prepareTemporalProjection(
            sequenceIndex, denseOutputFeatures, temporalOutputFeatures,
            temporalKernelSize, temporalBiasEnabled, tensorDecoder
        )
        return S5MegpoidSequenceProjectionStage(dense, temporal)
    }

    /**
     * Creates the model-backed dense projection + global normalization stage.
     * Dimensions must come from the active render-state descriptor.
     */
    fun preparePreResidualDenseNormalizationStage(
        inputFeatures: Int,
        outputFeatures: Int,
        tensorDecoder: S5TypedTensorDecoder = NativeS5TypedTensorDecoder
    ): S5MegpoidDenseNormalizationStage =
        preResidualTensorIndex.buildDenseNormalizationStage(
            inputFeatures = inputFeatures,
            outputFeatures = outputFeatures,
            tensorDecoder = tensorDecoder
        )

    /** Builds Dense + normalization after deriving both dimensions from the selected model tensors. */
    fun preparePreResidualDenseNormalizationStageFromModel(
        tensorDecoder: S5TypedTensorDecoder = NativeS5TypedTensorDecoder
    ): S5MegpoidDenseNormalizationStage =
        preResidualTensorIndex.buildDenseNormalizationStageFromModel(tensorDecoder)

    fun preparePreResidualDenseNormalizationStageForInputFeatures(
        inputFeatures: Int,
        tensorDecoder: S5TypedTensorDecoder = NativeS5TypedTensorDecoder
    ): S5MegpoidDenseNormalizationStage =
        preResidualTensorIndex.buildDenseNormalizationStageForInputFeatures(
            inputFeatures = inputFeatures,
            tensorDecoder = tensorDecoder
        )

    /**
     * Builds the sequence-major residual-block invocation plan recovered
     * from FUN_1800c7ad0. AI Megpoid V7 has four sequence slots, three
     * Temporal/Banked transitions, and a four-by-two residual grid.
     * The residual sweep is row 3 first, then Banked[0]/row 2,
     * Banked[1]/row 1, and Banked[2]/row 0.
     *
     * createSequenceTransitionPipeline() implements that native feedback order.
     */
    fun buildResidualBlockSchedule(sequenceCount: Int): S5MegpoidResidualBlockSchedule =
        S5MegpoidResidualBlockSchedule.megpoidV7(sequenceCount)

    /**
     * Lazily indexes the nine named neural layers in the shared VOCALOID7.vtmg.
     * This resolves actual model tensors but does not yet execute their network.
     */
    val namedLayerTensorIndex: S5MegpoidNamedLayerTensorIndex by lazy(
        LazyThreadSafetyMode.PUBLICATION
    ) {
        val sharedModel = models.members["VOCALOID7.vtmg"]
            ?: throw IllegalStateException("Shared VOCALOID7.vtmg model member is missing.")
        S5MegpoidNamedLayerTensorIndex.build(sharedModel.tree)
    }

    /**
     * Decodes and packs all nine shared named-layer weight/bias pairs into
     * the native BlockMatrix representation for a later inference stage.
     */
    fun prepareNamedLayerParameters(
        tensorDecoder: S5TypedTensorDecoder = NativeS5TypedTensorDecoder,
        matrixPacker: (FloatArray, Int, Int, Int) -> FloatArray =
            NativeS5TensorBridge::packMatrixBank,
        biasPacker: (FloatArray, Int, Int) -> FloatArray =
            NativeS5TensorBridge::packRowMajor
    ): List<S5MegpoidPackedNamedLayer> =
        namedLayerTensorIndex.packAllLayers(tensorDecoder, matrixPacker, biasPacker)


    /**
     * Creates a persistent native descriptor table for all nine named layers.
     * The caller owns the returned handle and must close it when the voicebank
     * is unloaded. This prepares BlockMatrix storage; it does not run inference.
     */
    fun prepareNativeNamedLayerParameterSet(
        tensorDecoder: S5TypedTensorDecoder = NativeS5TypedTensorDecoder
    ): S5MegpoidNativeParameterSet =
        namedLayerTensorIndex.prepareNativeParameterSet(tensorDecoder)

    /**
     * Prepares an operator-ready view of the shared VOCALOID7.vtmg graph
     * using the package's already-indexed tensors. This remains separate from
     * the AI_Megpoid.vtb2 Temporal/Alternate sequence pipeline: it does not
     * assign these nine layers to the VSM sequence descriptors or execute a
     * complete renderer graph.
     */
    fun prepareSharedVtmgProjectionPlan(
        tensorDecoder: S5TypedTensorDecoder = NativeS5TypedTensorDecoder,
        convertBanked: (FloatArray, Int, Int, Int, Int) -> FloatArray =
            NativeS5TensorBridge::convertVtmgBankWeightsForV0Naive
    ): S5VtmgMegpoidGraphPlan = S5VtmgMegpoidGraphPlanBuilder.build(
        index = namedLayerTensorIndex,
        tensorDecoder = tensorDecoder,
        convertBanked = convertBanked
    )
}

class S5VoicebankModelPackageAssembler(
    private val expectedSha256: Map<String, String> = AI_MEGPOID_V7_MODEL_SHA256
) {
    fun assemble(
        singerBankArchive: S5ModelArchive,
        sharedModelArchive: S5ModelArchive
    ): S5VoicebankModelPackage {
        val requiredBankMembers = setOf(
            "AI_Megpoid.vtb2",
            "AI_Megpoid.vpit"
        )
        val requiredSharedMembers = setOf(
            "COMMON7.vpit",
            "VOCALOID7.vhnv",
            "VOCALOID7.vtmg"
        )

        require(singerBankArchive.members.keys.containsAll(requiredBankMembers)) {
            "The singer archive must contain AI_Megpoid.vtb2 and AI_Megpoid.vpit."
        }
        require(sharedModelArchive.members.keys.containsAll(requiredSharedMembers)) {
            "The shared archive must contain COMMON7.vpit, VOCALOID7.vhnv and VOCALOID7.vtmg."
        }

        val combined = singerBankArchive.mergedWith(sharedModelArchive)
        require(combined.members.keys.containsAll(expectedSha256.keys)) {
            "The combined model set is missing one or more required AI Megpoid V7 members."
        }

        expectedSha256.forEach { (fileName, expectedHash) ->
            val actualHash = combined.members[fileName]?.sha256
                ?: throw IllegalArgumentException("Model member '$fileName' is missing.")
            require(actualHash.equals(expectedHash, ignoreCase = true)) {
                "Model member '$fileName' does not match the AI Megpoid V7 manifest hash."
            }
        }

        return S5VoicebankModelPackage(
            voicebankId = AI_MEGPOID_V7_ID,
            componentId = AI_MEGPOID_V7_COMPONENT_ID,
            models = combined
        )
    }

    companion object {
        const val AI_MEGPOID_V7_ID = "ai_megpoid_v7"
        const val AI_MEGPOID_V7_COMPONENT_ID = "BEAF64G3DYXLRECA"

        val AI_MEGPOID_V7_MODEL_SHA256: Map<String, String> = mapOf(
            "AI_Megpoid.vtb2" to "f09cad94a1c56c3ea5e96e77ae13887edbcb9cd52f0cd4167731f8d539c42f6a",
            "AI_Megpoid.vpit" to "40affbf4f76331655866821c2f6b589cc02cb0b0964c21bf48c92f283c0e846f",
            "VOCALOID7.vtmg" to "3384cc85fa5ccea1c3203b4ae7aee687a059ec67a7d3a9ebecb8c57170d2b36d",
            "COMMON7.vpit" to "2611bf3c7079ef97851f4103f7d88b9d900a1cbf7e4cffe61ae8d904c2273751",
            "VOCALOID7.vhnv" to "d8de8bfbf6ef4c9829431e09a29e4b105524d22faaada9001552cd89cb61d570"
        )
    }
}
