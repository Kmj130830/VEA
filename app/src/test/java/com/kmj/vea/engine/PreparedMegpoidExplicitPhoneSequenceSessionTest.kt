package com.kmj.vea.engine

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.assertThrows
import org.junit.Test

class PreparedMegpoidExplicitPhoneSequenceSessionTest {
    private data class BlockCall(val row: Int, val column: Int)

    private class IdentityResidualNode(
        override val row: Int,
        override val column: Int,
        override val channels: Int,
        private val calls: MutableList<BlockCall>
    ) : S5MegpoidResidualBlockNode {
        override fun runChunk(residualInput: FloatArray, epsilon: Float): FloatArray {
            calls += BlockCall(row, column)
            return residualInput.copyOf()
        }

        override fun resetHistory() = Unit
    }

    private data class Fixture(
        val session: PreparedMegpoidExplicitPhoneSequenceSession,
        val calls: MutableList<BlockCall>,
        val pipeline: S5MegpoidAlternateSequenceTransitionPipeline
    )

    private fun fixture(
        nativeCategoryIndex: S5MegpoidNativePhoneCategoryIndex? = null
    ): Fixture {
        val inputFeatures = 29
        val channels = 32
        val dense = S5MegpoidDenseNormalizationStage(
            projection = S5MegpoidDenseProjection(
                inputFeatures = inputFeatures,
                outputFeatures = channels,
                weights = FloatArray(inputFeatures * channels),
                bias = null
            ),
            normalization = S5MegpoidGlobalFeatureNormalization(
                features = channels,
                scale = FloatArray(channels) { 1f },
                bias = FloatArray(channels),
                epsilon = 1.0e-6f
            )
        )
        val temporal = List(3) {
            S5MegpoidTemporalStridedConvolution(
                inputFeatures = channels,
                outputFeatures = channels,
                kernelSize = 3,
                weights = FloatArray(channels * channels * 3),
                bias = FloatArray(channels)
            )
        }
        val alternate = List(3) {
            S5MegpoidAlternateTemporalProjection(
                inputFeatures = channels,
                outputFeatures = channels,
                weights = FloatArray(channels * channels * 3),
                bias = FloatArray(channels)
            )
        }
        val calls = mutableListOf<BlockCall>()
        val residual = S5MegpoidResidualBlockExecutor(
            nodes = buildList {
                for (row in 0 until S5MegpoidRuntimeBlockFactoryKeys.BLOCK_ROWS) {
                    for (column in 0 until S5MegpoidRuntimeBlockFactoryKeys.BLOCK_COLUMNS) {
                        add(IdentityResidualNode(row, column, channels, calls))
                    }
                }
            }
        )
        val pipeline = S5MegpoidAlternateSequenceTransitionPipeline.fromModelStages(
            denseStage = dense,
            temporalStages = temporal,
            alternateStages = alternate,
            residualExecutor = residual
        )
        return Fixture(
            PreparedMegpoidExplicitPhoneSequenceSession(
                pipeline = pipeline,
                nativeCategoryIndex = nativeCategoryIndex
            ),
            calls,
            pipeline
        )
    }

    private fun schedule(
        phoneCount: Int = 49,
        phonemeText: String = List(phoneCount) { "a" }.joinToString(" "),
        samplesPerPhone: Long = 441L
    ): VsmRenderSchedule {
        val sampleRate = 44_100
        val totalSamples = phoneCount.toLong() * samplesPerPhone
        val note = VsmScheduledNote(
            trackId = "track-1",
            clipId = "clip-1",
            noteId = "note-1",
            absoluteStartTick = 0L,
            durationTicks = 480L,
            absoluteStartSample = 0L,
            frameOffsetInChunk = 0,
            pitch = 60,
            durationSamples = totalSamples,
            sampleRate = sampleRate,
            lyric = "test",
            phoneme = phonemeText
        )
        val chunkSamples = 256
        val chunkCount = ((totalSamples + chunkSamples - 1L) / chunkSamples).toInt()
        val chunks = List(chunkCount) { index ->
            val start = index.toLong() * chunkSamples
            val valid = minOf(chunkSamples.toLong(), totalSamples - start).toInt()
            VsmInputChunk(
                index = index,
                startSample = start,
                renderSampleCount = chunkSamples,
                validSampleCount = valid,
                noteStarts = if (index == 0) listOf(note) else emptyList()
            )
        }
        return VsmRenderSchedule(
            sampleRate = sampleRate,
            chunkSamples = chunkSamples,
            totalSampleCount = totalSamples,
            chunks = chunks
        )
    }

    private fun descriptor(
        categoryWidth: Int = 14,
        layoutMode: Int = 0,
        framePeriodSeconds: Float? = null
    ) = S5ApiDefaultPhoneFeatureDescriptor(
        categoryWidthAt10 = categoryWidth,
        minimumPhoneSecondsAt14 = 0.005f,
        maximumPhoneSecondsAt18 = 0.030f,
        followingContextCountAt1C = 0,
        precedingContextCountAt20 = 1,
        includeLeadingFlagPairAt24 = false,
        layoutModeAt25 = layoutMode,
        framePeriodSecondsAt30 = framePeriodSeconds
    )

    @Test
    fun usesSelectedMegpoidCategoryIdsForBothDenseRowsAndFrameControl() {
        val nativeIndex = S5MegpoidNativePhoneCategoryIndex.fromSelectedModelContext(
            S5ModelObjectTree.parseUtf8(
                """{"${S5MegpoidNativePhoneCategoryIndex.PROPERTY_KEY}":{"a":0,"N":5}}"""
            )
        )
        val fixture = fixture(nativeCategoryIndex = nativeIndex)
        val result = fixture.session.process(
            schedule = schedule(),
            descriptor = descriptor(framePeriodSeconds = 0.01f),
            gemm = ReferenceS5MegpoidGemmKernel,
            statistics = ReferenceS5MegpoidStatisticsKernel,
            eventControlForCategories2To13 = 0.75f
        )

        val firstFeatureRow = result.phoneFeatureMatrix.row(0)
        // Model maps "a" to category 0. The legacy editor map would put it at 2.
        assertEquals(1f, firstFeatureRow[1], 0f)
        assertEquals(0f, firstFeatureRow[3], 0f)
        assertTrue(result.frameAlignment!!.eventControlByFrame.all { it == -1f })
    }

    @Test
    fun preservesJapaneseNasalBackslashLabelThroughMegpoidSequencePreparation() {
        val nativeIndex = S5MegpoidNativePhoneCategoryIndex.fromSelectedModelContext(
            S5ModelObjectTree.parseUtf8(
                """{"${S5MegpoidNativePhoneCategoryIndex.PROPERTY_KEY}":{"N":5}}"""
            )
        )
        val fixture = fixture(nativeCategoryIndex = nativeIndex)
        val result = fixture.session.process(
            schedule = schedule(phonemeText = List(49) { "N\\" }.joinToString(" ")),
            descriptor = descriptor(framePeriodSeconds = 0.01f),
            gemm = ReferenceS5MegpoidGemmKernel,
            statistics = ReferenceS5MegpoidStatisticsKernel,
            eventControlForCategories2To13 = 0.75f
        )

        assertTrue(result.featureEvents.all { it.phoneLabel == "N\\" })
        assertEquals(1f, result.phoneFeatureMatrix.row(0)[1 + 5], 0f)
        assertTrue(result.frameAlignment!!.eventControlByFrame.all { it == 0.75f })

        val pitchInputs = result.buildFramePitchInputs(
            distributionWidth = 4,
            minimumFrequencyHz = 100f,
            maximumFrequencyHz = 1000f
        )
        assertTrue(pitchInputs.preparedEvents.all { it.phoneLabel == "N\\" })
    }

    @Test
    fun preflightsTemporalAlternateAndResidualPositionScheduleBeforeExecution() {
        val fixture = fixture()
        val plan = fixture.pipeline.buildFrameExecutionPlan(inputPositions = 49)

        assertEquals(49, plan.inputPositions)
        assertEquals(listOf(25, 13, 7), plan.temporalOutputPositions)
        assertEquals(7, plan.residualRow3InputPositions)
        assertEquals(listOf(14, 28, 56), plan.alternateOutputPositions)
        assertEquals(listOf(2, 1, 0), plan.residualRowsAfterAlternate)
        assertEquals(56, plan.outputPositions)
        assertTrue(fixture.calls.isEmpty())
    }

    @Test
    fun rejectsTooShortTemporalOutputBeforeAnyResidualHistoryRowRuns() {
        val fixture = fixture()
        val tooShortInputPositions =
            fixture.pipeline.minimumInputPositionsForResidualHistory() - 1
        val input = FloatArray(29 * tooShortInputPositions)

        assertThrows(IllegalArgumentException::class.java) {
            fixture.pipeline.run(
                input = input,
                inputPositions = tooShortInputPositions,
                gemm = ReferenceS5MegpoidGemmKernel,
                statistics = ReferenceS5MegpoidStatisticsKernel
            )
        }
        assertTrue(fixture.calls.isEmpty())
    }

    @Test
    fun runsExplicitNotePhonesThroughDenseTemporalAlternateAndResidualStages() {
        val fixture = fixture()
        val result = fixture.session.process(
            schedule = schedule(),
            descriptor = descriptor(),
            gemm = ReferenceS5MegpoidGemmKernel,
            statistics = ReferenceS5MegpoidStatisticsKernel
        )

        assertEquals(49, result.alignment.explicitPhoneCount)
        assertEquals(0, result.alignment.fallbackPhoneLabels.size)
        assertEquals(49, result.phoneFeatureMatrix.rowCount)
        assertEquals(29, result.phoneFeatureMatrix.rowWidth)
        assertEquals(32, result.sequenceOutput.channels)
        assertEquals(56, result.sequenceOutput.positions)
        assertEquals(32 * 56, result.sequenceOutput.features.size)
        assertTrue(result.sequenceOutput.features.all { it.isFinite() })
        assertEquals(
            listOf(
                BlockCall(3, 0), BlockCall(3, 1),
                BlockCall(2, 0), BlockCall(2, 1),
                BlockCall(1, 0), BlockCall(1, 1),
                BlockCall(0, 0), BlockCall(0, 1)
            ),
            fixture.calls
        )
    }

    @Test
    fun feedsTimedFrameRowsRatherThanSingleEventRowsIntoVtb2SequenceModel() {
        val fixture = fixture()
        // One long phone event is expanded to 514 native 10 ms render frames.
        val result = fixture.session.process(
            schedule = schedule(
                phoneCount = 1,
                phonemeText = "a",
                samplesPerPhone = 226_800L
            ),
            descriptor = descriptor(framePeriodSeconds = 0.01f),
            gemm = ReferenceS5MegpoidGemmKernel,
            statistics = ReferenceS5MegpoidStatisticsKernel,
            eventControlForCategories2To13 = 0.75f
        )

        assertEquals(1, result.phoneFeatureMatrix.rowCount)
        assertEquals(514, result.frameAlignment!!.frameCount)
        assertEquals(514, result.frameAlignedPhoneFeatureMatrix!!.frameCount)
        assertEquals(29, result.frameAlignedPhoneFeatureMatrix!!.featureWidth)
        // Three stride-2 Temporal stages: 514 -> 257 -> 129 -> 65;
        // three Alternate stages double the axis: 65 -> 130 -> 260 -> 520.
        assertEquals(520, result.sequenceOutput.positions)
        assertEquals(32 * 520, result.sequenceOutput.features.size)
        assertTrue(result.sequenceOutput.features.all { it.isFinite() })
        assertTrue(fixture.calls.isNotEmpty())
    }

    @Test
    fun exposesNativeFrameAlignmentWithoutPretendingItIsTheSequenceOrSpectralOutput() {
        val fixture = fixture()
        val result = fixture.session.process(
            schedule = schedule(),
            descriptor = descriptor(framePeriodSeconds = 0.01f),
            gemm = ReferenceS5MegpoidGemmKernel,
            statistics = ReferenceS5MegpoidStatisticsKernel,
            eventControlForCategories2To13 = 1f
        )

        assertEquals(49, result.featureEvents.size)
        assertEquals(result.phoneFeatureMatrix.rowCount, result.featureEvents.size)
        assertTrue(result.frameAlignment != null)
        val frameAlignment = result.frameAlignment!!
        assertEquals(0.01f, frameAlignment.framePeriodSeconds, 0f)
        assertEquals(49, frameAlignment.frameCount)
        assertTrue(frameAlignment.eventIndexByFrame.all { it in result.featureEvents.indices })
        assertTrue(frameAlignment.eventControlByFrame.all { it == 1f || it == -1f })

        // These are different temporal domains: the timed phone frame map has
        // 49 slots, while the current neural sequence graph returns 56 slots.
        // The missing FUN_180076080/FUN_180077520 stateful bridge must align
        // them before the 513-bin acoustic output head is invoked.
        assertEquals(56, result.sequenceOutput.positions)
        assertTrue(frameAlignment.frameCount != result.sequenceOutput.positions)

        // Prepare the independent native timed-phone input contract without
        // treating the 56-position sequence output as the VTMG frame input.
        val timedInput = result.buildNativeTimedFrameInputMatrix()
        assertEquals(49, timedInput.frameCount)
        assertEquals(33, timedInput.featureWidth) // 29 phone features + four native controls.
        val firstFrame = timedInput.frame(0)
        assertArrayEquals(
            result.phoneFeatureMatrix.row(0),
            firstFrame.copyOfRange(0, result.phoneFeatureMatrix.rowWidth),
            0f
        )
        assertEquals(0f, firstFrame[29], 0f)
        assertEquals(1f, firstFrame[30], 0f)
        assertEquals(1f, firstFrame[31], 0f)
        assertTrue(firstFrame[32] in 0.8f..1f)
    }

    @Test
    fun buildsF0GateAndGaussianPitchTracksFromTheOriginalExplicitPhoneEvents() {
        val fixture = fixture()
        val result = fixture.session.process(
            schedule = schedule(),
            descriptor = descriptor(framePeriodSeconds = 0.01f),
            gemm = ReferenceS5MegpoidGemmKernel,
            statistics = ReferenceS5MegpoidStatisticsKernel,
            eventControlForCategories2To13 = 0.75f
        )

        val pitchInputs = result.buildFramePitchInputs(
            distributionWidth = 4,
            minimumFrequencyHz = 100f,
            maximumFrequencyHz = 1000f
        )

        // 0.01f widens to 0.009999999776..., so ceil(0.49 / period)
        // is 50 while the native phone ownership cast truncates to 49.
        assertEquals(50, pitchInputs.frameCount)
        assertEquals(49, result.frameAlignment!!.frameCount)
        assertEquals(49, pitchInputs.preparedEvents.size)
        assertTrue(pitchInputs.fundamentalFrequencyHzByFrame.all {
            kotlin.math.abs(it - 261.62558f) < 0.001f
        })
        assertTrue(pitchInputs.gateByFrame.all { it == 0f || it == 1f })
        assertEquals(50 * 4, pitchInputs.gaussianDistributionByFrame.size)
        assertTrue(pitchInputs.gaussianDistributionByFrame.all { it.isFinite() })
    }

    @Test
    fun keepsCeilingPitchExpansionSeparateFromTruncatedPhoneOwnershipFrames() {
        val fixture = fixture()
        val result = fixture.session.process(
            schedule = schedule(),
            descriptor = descriptor(framePeriodSeconds = 0.009f),
            gemm = ReferenceS5MegpoidGemmKernel,
            statistics = ReferenceS5MegpoidStatisticsKernel,
            eventControlForCategories2To13 = 0.75f
        )

        val pitchInputs = result.buildFramePitchInputs(
            distributionWidth = 3,
            minimumFrequencyHz = 100f,
            maximumFrequencyHz = 1000f
        )

        assertEquals(54, result.frameAlignment!!.frameCount)
        assertEquals(55, pitchInputs.frameCount)
        assertEquals(55 * 3, pitchInputs.gaussianDistributionByFrame.size)
    }

    @Test
    fun keepsNativeFrameAlignmentAbsentWhenTheDescriptorCaptureHasNoPlus30Field() {
        val fixture = fixture()
        val result = fixture.session.process(
            schedule = schedule(),
            descriptor = descriptor(),
            gemm = ReferenceS5MegpoidGemmKernel,
            statistics = ReferenceS5MegpoidStatisticsKernel
        )

        assertTrue(result.frameAlignment == null)
        assertEquals(result.phoneFeatureMatrix.rowCount, result.featureEvents.size)
        assertThrows(IllegalStateException::class.java) {
            result.buildNativeTimedFrameInputMatrix()
        }
        assertThrows(IllegalStateException::class.java) {
            result.buildFramePitchInputs(
                distributionWidth = 4,
                minimumFrequencyHz = 100f,
                maximumFrequencyHz = 1000f
            )
        }
    }

    @Test
    fun rejectsFrameAlignmentRequestWithoutNativeFramePeriod() {
        val fixture = fixture()
        assertThrows(IllegalStateException::class.java) {
            fixture.session.process(
                schedule = schedule(),
                descriptor = descriptor(),
                gemm = ReferenceS5MegpoidGemmKernel,
                statistics = ReferenceS5MegpoidStatisticsKernel,
                eventControlForCategories2To13 = 1f
            )
        }
    }

    @Test
    fun rejectsAutomaticPronunciationWhenNoteHasNoExplicitPhoneLabels() {
        val fixture = fixture()
        assertThrows(IllegalArgumentException::class.java) {
            fixture.session.process(
                schedule = schedule(phonemeText = ""),
                descriptor = descriptor(),
                gemm = ReferenceS5MegpoidGemmKernel,
                statistics = ReferenceS5MegpoidStatisticsKernel
            )
        }
    }

    @Test
    fun rejectsNonDefaultPhoneLayoutInsteadOfTreatingItAsModeZero() {
        val fixture = fixture()
        assertThrows(IllegalArgumentException::class.java) {
            fixture.session.process(
                schedule = schedule(),
                descriptor = descriptor(layoutMode = 3),
                gemm = ReferenceS5MegpoidGemmKernel,
                statistics = ReferenceS5MegpoidStatisticsKernel
            )
        }
    }

    @Test
    fun rejectsFeatureWidthMismatchAgainstLoadedDenseInput() {
        val fixture = fixture()
        assertThrows(IllegalArgumentException::class.java) {
            fixture.session.process(
                schedule = schedule(),
                descriptor = descriptor(categoryWidth = 15),
                gemm = ReferenceS5MegpoidGemmKernel,
                statistics = ReferenceS5MegpoidStatisticsKernel
            )
        }
    }

    @Test
    fun rejectsPhoneSequencesTooShortForTheResidualHistoryKernel() {
        val fixture = fixture()
        assertThrows(IllegalArgumentException::class.java) {
            fixture.session.process(
                schedule = schedule(phoneCount = 48),
                descriptor = descriptor(),
                gemm = ReferenceS5MegpoidGemmKernel,
                statistics = ReferenceS5MegpoidStatisticsKernel
            )
        }
    }
}
