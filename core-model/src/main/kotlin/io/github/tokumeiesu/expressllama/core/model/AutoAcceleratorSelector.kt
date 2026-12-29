package io.github.tokumeiesu.expressllama.core.model

/**
 * Automatically selects the newest compatible speculative decoding technology and best
 * accelerator backend (Snapdragon Hexagon HTP, Adreno OpenCL, Vulkan for Mali/Adreno/Tensor, or CPU)
 * without requiring the user to press a manual benchmark button.
 *
 * Manual user overrides are always respected. Prior runtime failures trigger silent fallback.
 */
object AutoAcceleratorSelector {
    private const val GIB = 1024L * 1024L * 1024L
    private const val HTP_SINGLE_SESSION_LIMIT_BYTES = 3L * GIB // HTP single session VA limit is ~3.5 GiB

    fun resolve(
        hardware: HardwareProfile,
        model: ModelAsset,
        overrides: ModelLaunchOverrides = ModelLaunchOverrides(),
        engineNativeLibDir: String,
        installedVariant: EngineVariant,
        failures: Set<AccelerationFailureRecord> = emptySet(),
        port: Int = 8080,
        host: String = "127.0.0.1",
        apiKey: String? = null,
        engineCapabilities: EngineCapabilities = EngineCapabilities.DEFAULT,
        openClCacheDir: String? = null,
        slotSaveDir: String? = null,
        sleepIdleSeconds: Int? = null,
        speedHistory: List<SpeedBenchmarkRecord> = emptyList(),
        forceNoHost: Boolean = false,
        forceAdrenoLargeBuffer: Boolean = false,
        forceDisableCompanions: Boolean = false,
        disableOpenClMoeGemmIq: Boolean = false,
        forceOpenClMoeGemvOnly: Boolean = false,
        disableMoeCacheFit: Boolean = false,
        skipMmprojForMemory: Boolean = false,
        forceIncludeMmproj: Boolean = false,
        extraFitReserveMiB: Int = 0,
        forceShrinkBatch: Boolean = false,
        forceNoMlock: Boolean = false,
        forceFitAuto: Boolean = false,
        forceLazyMode: Boolean = false,
    ): ResolvedLaunchConfig {
        val failedPairs = failures
            .filter { it.modelId == model.id }
            .map { it.backend to it.speculative }
            .toSet()

        val backend = chooseBackend(hardware, model, overrides, installedVariant, failedPairs, speedHistory)
        val dynamicSpecOverride = overrides.speculativeTypeId
            .trim()
            .lowercase()
            .takeIf { it.isNotEmpty() && it != "auto" }

        val (specMode, draftPath) = if (engineCapabilities.isProbed && !engineCapabilities.supportsSpecType && !engineCapabilities.supportsDraftModel) {
            SpeculativeMode.NONE to null
        } else if (dynamicSpecOverride == "none") {
            SpeculativeMode.NONE to null
        } else if (dynamicSpecOverride != null) {
            val matchedDraft = if (dynamicSpecOverride == "draft-mtp" && model.hasEmbeddedMtp) {
                null
            } else {
                model.sidecars.firstOrNull { sc ->
                    sc.fileName.contains(dynamicSpecOverride.removePrefix("draft-"), ignoreCase = true)
                }?.filePath
            }
            SpeculativeMode.AUTO to matchedDraft
        } else {
            chooseSpeculative(hardware, model, backend, overrides, failedPairs)
        }
        val activeSpecTypeValue: String? = when {
            dynamicSpecOverride == "none" -> null
            dynamicSpecOverride != null -> dynamicSpecOverride
            else -> when (specMode) {
                SpeculativeMode.DRAFT_DFLASH2 -> "draft-dflash2"
                SpeculativeMode.DRAFT_DFLASH -> "draft-dflash"
                SpeculativeMode.DRAFT_DSPARK -> "draft-dspark"
                SpeculativeMode.DRAFT_MTP -> "draft-mtp"
                // Zero-RAM self-speculative fallback (ngram-mod / ngram-simple) when no draft model exists.
                SpeculativeMode.NONE -> engineCapabilities.bestSelfSpeculativeType()
                else -> null
            }
        }?.takeIf { engineCapabilities.supportsSpecTypeValue(it) }

        val deviceArg = buildDeviceArg(backend, model, hardware, overrides)
        val (baseLoadMode, baseLazyMode) = chooseLoadModes(backend, model, overrides)
        val loadMode = if (forceLazyMode && !model.hasPerLayerEmbeddingsOrEngram) LoadMode.MMAP else baseLoadMode
        val lazyMode = if (forceLazyMode && loadMode == LoadMode.MMAP) LazyMode.ON else baseLazyMode
        val residentBytes = model.estimatedResidentBytes
        val fitAuto = backend != BackendType.CPU &&
            engineCapabilities.supportsFit &&
            (forceFitAuto ||
                residentBytes > (hardware.usableLlmRamBytes * 0.85).toLong() ||
                (model.isMoe && residentBytes > (hardware.usableLlmRamBytes * 0.75).toLong()))
        val baseContextSize = chooseContextSize(hardware, model, overrides)
        val contextSize = if (overrides.contextSize > 0) baseContextSize
        else if (forceShrinkBatch) minOf(baseContextSize, 2048)
        else baseContextSize
        val threads = chooseThreads(hardware, backend)
        val threadsBatch = chooseThreadsBatch(hardware, backend, threads)
        val (batchSize, ubatchSize) = if (forceShrinkBatch) (256 to 128) else chooseBatchSizes(hardware, backend)
        val flashAttn = if (overrides.flashAttention != "auto") {
            overrides.flashAttention
        } else {
            "auto"
        }

        val (kvK, kvV) = chooseKvCacheTypes(backend, contextSize, overrides)
        val draftMax = chooseDraftMax(backend, specMode, overrides)
        // Mobiinfer SM8750/SM8850 sweeps show cumulative p_min pruning reduces cold-expert UFS reads
        // on large lazy MoE models without hurting acceptance on confident tokens.
        val isLazyMoe = model.isMoe && model.lazyDiskBytes > 0L
        val draftPMin = when {
            activeSpecTypeValue == "draft-dflash2" && isLazyMoe -> 0.25f
            activeSpecTypeValue == "draft-dspark" && isLazyMoe -> 0.30f
            activeSpecTypeValue == "draft-dflash2" || activeSpecTypeValue == "draft-dspark" -> 0.0f
            else -> null
        }

        val explicitEnabled = overrides.enabledSidecarPaths?.toSet()
        fun isEnabled(sc: SidecarAsset, defaultOn: Boolean): Boolean =
            if (forceDisableCompanions) false
            else if (explicitEnabled != null) sc.filePath in explicitEnabled
            else defaultOn

        val mmprojDeferredForMemory = !forceIncludeMmproj && skipMmprojForMemory
        val mmprojPath = if (mmprojDeferredForMemory) {
            null
        } else {
            model.sidecars
                .firstOrNull { it.kind == SidecarKind.MMPROJ && isEnabled(it, true) }
                ?.takeIf { engineCapabilities.supportsMmproj }
                ?.filePath
        }

        val appliedCompanions = mutableListOf<String>()
        val extraCompanionArgs = buildCompanionArgs(
            model = model,
            overrides = overrides,
            engineCapabilities = engineCapabilities,
            isEnabled = ::isEnabled,
            appliedLabels = appliedCompanions,
        )

        val fitTargetMiB = if (fitAuto && (backend == BackendType.OPENCL_ADRENO || backend == BackendType.VULKAN)) {
            // Maximize usable RAM first (tight baseline reserve); progressive retries escalate
            // extraFitReserveMiB rather than pre-emptively spilling active experts to UFS.
            val baseTarget = if (backend == BackendType.OPENCL_ADRENO) {
                if (hardware.totalRamBytes >= 14L * GIB) 768 else 1024
            } else {
                if (hardware.totalRamBytes >= 14L * GIB) 1024 else 1280
            }
            (baseTarget + extraFitReserveMiB.coerceAtLeast(0)).coerceIn(512, 4096)
        } else {
            null
        }

        val env = buildEnv(
            backend = backend,
            engineNativeLibDir = engineNativeLibDir,
            hardware = hardware,
            model = model,
            deviceArg = deviceArg,
            openClCacheDir = openClCacheDir,
            forceAdrenoLargeBuffer = forceAdrenoLargeBuffer,
            disableOpenClMoeGemmIq = disableOpenClMoeGemmIq,
            forceOpenClMoeGemvOnly = forceOpenClMoeGemvOnly,
        )
        val cliArgs = buildCliArgs(
            model = model,
            deviceArg = deviceArg,
            backend = backend,
            specTypeValue = activeSpecTypeValue,
            draftModelPath = draftPath,
            mmprojPath = mmprojPath,
            draftMaxTokens = draftMax,
            draftPMin = draftPMin,
            loadMode = loadMode,
            lazyMode = lazyMode,
            flashAttention = flashAttn,
            contextSize = contextSize,
            explicitContextOverride = overrides.contextSize > 0,
            fitAuto = fitAuto,
            fitTargetMiB = fitTargetMiB,
            fitCtxSize = if (hardware.totalRamBytes >= 10L * GIB) 8192 else 4096,
            forceNoHost = forceNoHost,
            forceNoMlock = forceNoMlock,
            disableMoeCacheFit = disableMoeCacheFit,
            threads = threads,
            threadsBatch = threadsBatch,
            highPriorityDecode = backend != BackendType.CPU && hardware.isSnapdragon8Elite,
            batchSize = batchSize,
            ubatchSize = ubatchSize,
            slotSaveDir = slotSaveDir,
            sleepIdleSeconds = sleepIdleSeconds,
            kvCacheTypeK = kvK,
            kvCacheTypeV = kvV,
            port = port,
            host = host,
            apiKey = apiKey,
            customArgs = overrides.customArgs,
            engineCapabilities = engineCapabilities,
            extraCompanionArgs = extraCompanionArgs,
        )

        val badge = buildBadgeLabel(backend, hardware, activeSpecTypeValue, appliedCompanions.size)
        val reason = buildReasonSummary(backend, hardware, model, activeSpecTypeValue, appliedCompanions, lazyMode, fitAuto) +
            if (mmprojDeferredForMemory && model.sidecars.any { it.kind == SidecarKind.MMPROJ }) " / RAM確保のためmmproj省略" else ""

        return ResolvedLaunchConfig(
            backend = backend,
            deviceArg = deviceArg,
            nGpuLayers = when {
                backend == BackendType.CPU -> 0
                fitAuto -> -1
                else -> 99
            },
            speculative = specMode,
            draftModelPath = draftPath,
            mmprojPath = mmprojPath,
            draftMaxTokens = draftMax,
            draftPMin = draftPMin,
            loadMode = loadMode,
            lazyMode = lazyMode,
            flashAttention = flashAttn,
            contextSize = contextSize,
            threads = threads,
            kvCacheTypeK = kvK,
            kvCacheTypeV = kvV,
            env = env,
            cliArgs = cliArgs,
            badgeLabel = badge,
            reasonSummary = reason,
            appliedCompanions = appliedCompanions,
            fitAuto = fitAuto,
        )
    }

    private fun chooseBackend(
        hardware: HardwareProfile,
        model: ModelAsset,
        overrides: ModelLaunchOverrides,
        installedVariant: EngineVariant,
        failedPairs: Set<Pair<BackendType, SpeculativeMode>>,
        speedHistory: List<SpeedBenchmarkRecord> = emptyList(),
    ): BackendType {
        if (overrides.backend != BackendType.AUTO) return overrides.backend

        fun isFailed(b: BackendType) = failedPairs.any { it.first == b && it.second == SpeculativeMode.NONE }

        val healthyBackends = buildList {
            if (installedVariant == EngineVariant.SNAPDRAGON && hardware.isSnapdragon) {
                if (hardware.hexagonProbeOk && !isFailed(BackendType.HEXAGON_HTP)) add(BackendType.HEXAGON_HTP)
                if (hardware.openClProbeOk && !isFailed(BackendType.OPENCL_ADRENO)) add(BackendType.OPENCL_ADRENO)
                if (hardware.vulkanProbeOk && !isFailed(BackendType.VULKAN)) add(BackendType.VULKAN)
            } else if (installedVariant == EngineVariant.VULKAN && hardware.vulkanProbeOk && !isFailed(BackendType.VULKAN)) {
                add(BackendType.VULKAN)
            }
            add(BackendType.CPU)
        }

        // If the user's device already recorded real tok/s measurements across multiple healthy backends,
        // automatically prefer the measurably fastest one (avoiding stuck 4 tok/s choices).
        val modelRecords = speedHistory.filter { it.modelId == model.id && it.backend in healthyBackends && it.tokensPerSecond > 0.0 }
        val distinctMeasuredBackends = modelRecords.map { it.backend }.distinct()
        if (distinctMeasuredBackends.size >= 2) {
            val fastest = modelRecords.maxByOrNull { it.tokensPerSecond }?.backend
            if (fastest != null) return fastest
        }

        val htpFriendlyQuant = model.quantKind == GgufQuantKind.Q4_0 ||
            model.quantKind == GgufQuantKind.Q8_0 ||
            model.quantKind == GgufQuantKind.MXFP4

        if (installedVariant == EngineVariant.SNAPDRAGON && hardware.isSnapdragon) {
            // Snapdragon (e.g. 8 Elite SM8750 / Hexagon v79):
            // Use Hexagon NPU for HTP-optimal quants (Q4_0, MXFP4, Q8_0).
            if (htpFriendlyQuant && hardware.hexagonProbeOk && !isFailed(BackendType.HEXAGON_HTP)) {
                return BackendType.HEXAGON_HTP
            }
            // For UD-* / K-quants / I-quants, prefer Adreno OpenCL if healthy.
            if (hardware.openClProbeOk && !isFailed(BackendType.OPENCL_ADRENO)) {
                return BackendType.OPENCL_ADRENO
            }
            // Fall back to Hexagon NPU even on mixed quants if OpenCL is unavailable.
            if (hardware.hexagonProbeOk && !isFailed(BackendType.HEXAGON_HTP)) {
                return BackendType.HEXAGON_HTP
            }
            if (hardware.vulkanProbeOk && !isFailed(BackendType.VULKAN)) {
                return BackendType.VULKAN
            }
            return BackendType.CPU
        }

        // Vulkan engine plugin (ARM Mali / Immortalis / Google Tensor / Dimensity / Exynos / Adreno Vulkan).
        if (installedVariant == EngineVariant.VULKAN && hardware.vulkanProbeOk && !isFailed(BackendType.VULKAN)) {
            return BackendType.VULKAN
        }

        return BackendType.CPU
    }

    private fun chooseSpeculative(
        hardware: HardwareProfile,
        model: ModelAsset,
        backend: BackendType,
        overrides: ModelLaunchOverrides,
        failedPairs: Set<Pair<BackendType, SpeculativeMode>>,
    ): Pair<SpeculativeMode, String?> {
        if (overrides.speculative == SpeculativeMode.NONE) {
            return SpeculativeMode.NONE to null
        }

        val candidates = mutableListOf<Pair<SpeculativeMode, String?>>()
        if (overrides.speculative != SpeculativeMode.AUTO) {
            val sidecar = when (overrides.speculative) {
                SpeculativeMode.DRAFT_DFLASH2 -> model.sidecars.firstOrNull { it.kind == SidecarKind.DRAFT_DFLASH2 }?.filePath
                SpeculativeMode.DRAFT_DFLASH -> model.sidecars.firstOrNull { it.kind == SidecarKind.DRAFT_DFLASH }?.filePath
                SpeculativeMode.DRAFT_DSPARK -> model.sidecars.firstOrNull { it.kind == SidecarKind.DRAFT_DSPARK }?.filePath
                SpeculativeMode.DRAFT_MTP -> model.sidecars.firstOrNull { it.kind == SidecarKind.MTP_HEAD }?.filePath
                else -> null
            }
            return overrides.speculative to sidecar
        }

        // Prefer newest speculative decoding technology: DFlash2 > DFlash > DSpark > MTP (embedded/sidecar).
        model.sidecars.firstOrNull { it.kind == SidecarKind.DRAFT_DFLASH2 }?.let {
            candidates += SpeculativeMode.DRAFT_DFLASH2 to it.filePath
        }
        model.sidecars.firstOrNull { it.kind == SidecarKind.DRAFT_DFLASH }?.let {
            candidates += SpeculativeMode.DRAFT_DFLASH to it.filePath
        }
        model.sidecars.firstOrNull { it.kind == SidecarKind.DRAFT_DSPARK }?.let {
            candidates += SpeculativeMode.DRAFT_DSPARK to it.filePath
        }
        if (model.hasEmbeddedMtp) {
            candidates += SpeculativeMode.DRAFT_MTP to null
        } else {
            model.sidecars.firstOrNull { it.kind == SidecarKind.MTP_HEAD }?.let {
                candidates += SpeculativeMode.DRAFT_MTP to it.filePath
            }
        }

        val residentBytes = model.estimatedResidentBytes

        // On pure CPU devices, only enable DFlash/MTP if there is comfortable RAM headroom;
        // Snapdragon 8 Elite (Oryon + GPU/NPU) runs them freely when accelerator-backed.
        val allowSpeculative = backend != BackendType.CPU ||
            hardware.estimateRamFit(residentBytes) == RamFitLevel.COMFORTABLE

        if (!allowSpeculative) return SpeculativeMode.NONE to null

        for ((mode, draftPath) in candidates) {
            if ((backend to mode) !in failedPairs) {
                val draftSize = draftPath?.let { p -> model.sidecars.firstOrNull { it.filePath == p }?.sizeBytes } ?: 0L
                if (hardware.estimateRamFit(residentBytes + draftSize) != RamFitLevel.EXCEEDS) {
                    return mode to draftPath
                }
            }
        }
        return SpeculativeMode.NONE to null
    }

    private fun buildDeviceArg(
        backend: BackendType,
        model: ModelAsset,
        hardware: HardwareProfile,
        overrides: ModelLaunchOverrides,
    ): String? {
        val residentBytes = model.estimatedResidentBytes
        return when (backend) {
            BackendType.HEXAGON_HTP -> {
                val sessions = if (overrides.htpSessionCount > 0) {
                    overrides.htpSessionCount.coerceIn(1, 4)
                } else if (residentBytes <= HTP_SINGLE_SESSION_LIMIT_BYTES) {
                    1
                } else {
                    // Layer-split across virtual HTP sessions to stay inside each ~3.5 GiB VA window.
                    val needed = ((residentBytes + HTP_SINGLE_SESSION_LIMIT_BYTES - 1) / HTP_SINGLE_SESSION_LIMIT_BYTES).toInt()
                    needed.coerceIn(2, 4)
                }
                if (sessions == 1) "HTP0:0" else (0 until sessions).joinToString(",") { "HTP0:$it" }
            }
            BackendType.OPENCL_ADRENO -> "GPUOpenCL"
            BackendType.VULKAN -> "Vulkan0"
            BackendType.CPU, BackendType.AUTO -> null
        }
    }

    private fun chooseLoadModes(
        backend: BackendType,
        model: ModelAsset,
        overrides: ModelLaunchOverrides,
    ): Pair<LoadMode, LazyMode> {
        val residentBytes = model.estimatedResidentBytes
        val multiSessionHtp = backend == BackendType.HEXAGON_HTP &&
            !model.hasPerLayerEmbeddingsOrEngram &&
            residentBytes > HTP_SINGLE_SESSION_LIMIT_BYTES
        val loadMode = when {
            overrides.loadMode != LoadMode.AUTO -> overrides.loadMode
            model.hasPerLayerEmbeddingsOrEngram -> LoadMode.MMAP // Keep PLE/Engram shards on UFS storage via mmap lazy read.
            multiSessionHtp -> LoadMode.NONE // Matches upstream llama.cpp Snapdragon multi-session guidance.
            else -> LoadMode.MMAP
        }
        val lazyMode = when {
            overrides.lazyMode != LazyMode.AUTO -> overrides.lazyMode
            loadMode != LoadMode.MMAP -> LazyMode.OFF // lazy-mode requires mmap.
            model.hasPerLayerEmbeddingsOrEngram -> LazyMode.ON
            residentBytes > 4L * GIB -> LazyMode.AUTO
            else -> LazyMode.OFF
        }
        return loadMode to lazyMode
    }

    private fun chooseContextSize(
        hardware: HardwareProfile,
        model: ModelAsset,
        overrides: ModelLaunchOverrides,
    ): Int {
        if (overrides.contextSize > 0) return overrides.contextSize
        val remaining = hardware.usableLlmRamBytes - model.estimatedResidentBytes
        return when {
            remaining >= 5L * GIB -> 16384
            remaining >= 3L * GIB -> 8192
            remaining >= 1536L * 1024 * 1024 -> 4096
            else -> 2048
        }
    }

    private fun chooseThreads(hardware: HardwareProfile, backend: BackendType): Int {
        val cores = hardware.cpuCores.coerceAtLeast(2)
        return when {
            backend == BackendType.HEXAGON_HTP -> 4
            hardware.isSnapdragon8Elite -> 6 // Oryon 2 Prime + 4 Perf sweet spot for decode.
            else -> (cores - 2).coerceIn(2, 6)
        }
    }

    private fun chooseThreadsBatch(hardware: HardwareProfile, backend: BackendType, decodeThreads: Int): Int {
        val cores = hardware.cpuCores.coerceAtLeast(2)
        return when {
            backend == BackendType.HEXAGON_HTP -> minOf(cores, 6)
            hardware.isSnapdragon8Elite -> minOf(cores, 8) // Oryon has 2P + 6P (no E-cores), full prefill width.
            else -> maxOf(decodeThreads, (cores - 1).coerceIn(2, 8))
        }
    }

    private fun chooseBatchSizes(hardware: HardwareProfile, backend: BackendType): Pair<Int, Int> {
        val highRam = hardware.totalRamBytes >= 11L * GIB
        return when (backend) {
            BackendType.OPENCL_ADRENO -> if (highRam) 512 to 512 else 512 to 256
            BackendType.VULKAN -> if (highRam) 512 to 512 else 256 to 256
            BackendType.HEXAGON_HTP -> 512 to 256
            BackendType.CPU, BackendType.AUTO -> if (highRam) 512 to 256 else 256 to 128
        }
    }

    private fun chooseKvCacheTypes(
        backend: BackendType,
        contextSize: Int,
        overrides: ModelLaunchOverrides,
    ): Pair<String?, String?> {
        if (overrides.kvCacheTypeK != null || overrides.kvCacheTypeV != null) {
            return overrides.kvCacheTypeK to overrides.kvCacheTypeV
        }
        return when (backend) {
            // Do NOT force q8_0 KV cache on Adreno OpenCL by default (avoids init crash on affected drivers).
            BackendType.OPENCL_ADRENO -> null to null
            BackendType.HEXAGON_HTP -> "q8_0" to "q8_0"
            // Mobiinfer auto Q8_0 KV policy: halve KV footprint on long contexts (>16K) for Vulkan/CPU.
            BackendType.VULKAN, BackendType.CPU, BackendType.AUTO ->
                if (contextSize > 16384) "q8_0" to "q8_0" else null to null
        }
    }

    private fun chooseDraftMax(
        backend: BackendType,
        specMode: SpeculativeMode,
        overrides: ModelLaunchOverrides,
    ): Int {
        if (overrides.draftMaxTokens > 0) return overrides.draftMaxTokens
        return when (specMode) {
            SpeculativeMode.DRAFT_DFLASH2, SpeculativeMode.DRAFT_DSPARK -> if (backend == BackendType.OPENCL_ADRENO) 7 else 7
            SpeculativeMode.DRAFT_DFLASH -> if (backend == BackendType.OPENCL_ADRENO) 7 else 12
            SpeculativeMode.DRAFT_MTP -> 2
            else -> 0
        }
    }

    private fun isIqQuantModel(model: ModelAsset): Boolean =
        model.quantKind == GgufQuantKind.I_QUANT ||
            model.quantLabel.contains("IQ", ignoreCase = true) ||
            Regex("""(?:^|[-_])iq[1-4]""", RegexOption.IGNORE_CASE).containsMatchIn(model.displayName)

    private fun buildEnv(
        backend: BackendType,
        engineNativeLibDir: String,
        hardware: HardwareProfile,
        model: ModelAsset,
        deviceArg: String?,
        openClCacheDir: String?,
        forceAdrenoLargeBuffer: Boolean,
        disableOpenClMoeGemmIq: Boolean = false,
        forceOpenClMoeGemvOnly: Boolean = false,
    ): Map<String, String> = buildMap {
        // Keep LD_LIBRARY_PATH clean when Hexagon works without vendor dirs (per llama.cpp#27677),
        // prefer shim/clean dirs for Hexagon when recorded, and use dynamically resolved dirs
        // (system-first or symlink shim) when bionic reports missing DT_NEEDED libs (e.g. libOpenCL.so).
        val useCleanHexEnv = backend == BackendType.HEXAGON_HTP && hardware.hexagonRequiresCleanEnv
        val useHexSpecificDirs = backend == BackendType.HEXAGON_HTP &&
            !useCleanHexEnv &&
            hardware.hexagonExtraLibDirs.isNotEmpty()
        val selectedExtraDirs = when {
            useCleanHexEnv -> emptyList()
            useHexSpecificDirs -> hardware.hexagonExtraLibDirs
            else -> hardware.extraLibDirs
        }
        val libDirs = buildList {
            add(engineNativeLibDir)
            selectedExtraDirs.forEach { d -> if (d.isNotBlank() && d != engineNativeLibDir) add(d) }
        }.distinct()
        put("LD_LIBRARY_PATH", libDirs.joinToString(":"))
        if (!useCleanHexEnv && !useHexSpecificDirs && hardware.extraEnv.isNotEmpty()) {
            hardware.extraEnv.forEach { (k, v) -> if (k.isNotBlank() && v.isNotBlank()) put(k, v) }
        }
        if (backend == BackendType.HEXAGON_HTP) {
            put("ADSP_LIBRARY_PATH", engineNativeLibDir)
            put("GGML_HEXAGON_LIBHTP_DIR", engineNativeLibDir)
            put("GGML_HEXAGON_DEVICES", deviceArg?.takeIf { it.startsWith("HTP") } ?: "HTP0:0")
        }
        if (backend == BackendType.OPENCL_ADRENO) {
            if (!openClCacheDir.isNullOrBlank()) {
                put("GGML_OPENCL_KERNEL_CACHE_DIR", openClCacheDir)
            }
            if (forceAdrenoLargeBuffer || model.estimatedResidentBytes > 3L * GIB) {
                put("GGML_OPENCL_ADRENO_USE_LARGE_BUFFER", "1")
            }
            // Work around upstream llama.cpp ggml-opencl bug in moe_router_reoerder()/ggml_cl_moe_gemm_iq_aos():
            // moe_router_reoerder computes ne02 = nb21 / nb[0] (n_expert_used) while ggml_cl_moe_gemm_iq_aos
            // creates a clCreateSubBuffer sized for src0->ne[2] (e.g. 256 experts), crashing with CL_INVALID_VALUE (-30).
            if (disableOpenClMoeGemmIq || (model.isMoe && isIqQuantModel(model))) {
                put("GGML_OPENCL_MOE_GEMM_IQ", "0")
            }
            if (forceOpenClMoeGemvOnly) {
                put("GGML_OPENCL_MOE_GEMV_MAX_TOK", "1")
            }
        }
        if (backend == BackendType.VULKAN && hardware.vulkanCoopmatDisabled) {
            put("GGML_VK_DISABLE_COOPMAT", "1")
        }
        // MobiInfer-Android runtime controls (Apache-2.0 non-commercial): harmlessly ignored by stock
        // llama.cpp while enabling elastic MoE slab window, auto chunk paging, and LMK headroom on
        // MobiInfer-compatible builds.
        if (model.isMoe) {
            put("LLAMA_MOE_IO_THREADS", "4")
            put("LLAMA_MOE_AUTO_WINDOW", "1")
            put("LLAMA_MOE_DYNAMIC_WINDOW", "1")
            if (model.lazyDiskBytes > 0L || model.estimatedResidentBytes > (hardware.usableLlmRamBytes * 0.70).toLong()) {
                put("LLAMA_MOE_CHUNK_PAGING", "1")
            }
        }
    }

    private fun buildCompanionArgs(
        model: ModelAsset,
        overrides: ModelLaunchOverrides,
        engineCapabilities: EngineCapabilities,
        isEnabled: (SidecarAsset, Boolean) -> Boolean,
        appliedLabels: MutableList<String>,
    ): List<String> = buildList {
        // LoRA adapters (supports multiple comma-separated + optional scaling via --lora-scaled).
        val activeLoras = model.sidecars.filter { sc ->
            sc.kind == SidecarKind.LORA_ADAPTER &&
                isEnabled(sc, sc.fileName.contains("repair", ignoreCase = true))
        }
        if (activeLoras.isNotEmpty()) {
            val hasCustomScale = activeLoras.any { (overrides.sidecarScales[it.filePath] ?: 1.0f) != 1.0f }
            if (hasCustomScale && engineCapabilities.supportsLoraScaled) {
                val argVal = activeLoras.joinToString(",") { sc ->
                    val scale = overrides.sidecarScales[sc.filePath] ?: 1.0f
                    "${sc.filePath}:${"%.2f".format(java.util.Locale.US, scale)}"
                }
                add("--lora-scaled"); add(argVal)
                activeLoras.forEach { appliedLabels += it.label.ifBlank { it.fileName } }
            } else if (engineCapabilities.supportsLora) {
                add("--lora"); add(activeLoras.joinToString(",") { it.filePath })
                activeLoras.forEach { appliedLabels += it.label.ifBlank { it.fileName } }
            }
        }

        // Control vectors (supports multiple comma-separated + optional scaling).
        val activeCvecs = model.sidecars.filter { sc ->
            sc.kind == SidecarKind.CONTROL_VECTOR && isEnabled(sc, false)
        }
        if (activeCvecs.isNotEmpty()) {
            val hasCustomScale = activeCvecs.any { (overrides.sidecarScales[it.filePath] ?: 1.0f) != 1.0f }
            if (hasCustomScale && engineCapabilities.supportsControlVectorScaled) {
                val argVal = activeCvecs.joinToString(",") { sc ->
                    val scale = overrides.sidecarScales[sc.filePath] ?: 1.0f
                    "${sc.filePath}:${"%.2f".format(java.util.Locale.US, scale)}"
                }
                add("--control-vector-scaled"); add(argVal)
                activeCvecs.forEach { appliedLabels += it.label.ifBlank { it.fileName } }
            } else if (engineCapabilities.supportsControlVector) {
                add("--control-vector"); add(activeCvecs.joinToString(",") { it.filePath })
                activeCvecs.forEach { appliedLabels += it.label.ifBlank { it.fileName } }
            }
        }

        // Vocoder and any future rule-defined companion flags discovered in sidecar-index.json.
        val genericCompanions = model.sidecars.filter { sc ->
            sc.kind == SidecarKind.VOCODER || sc.kind == SidecarKind.OTHER_COMPANION
        }.filter { isEnabled(it, false) }

        val groupedGeneric = genericCompanions.groupBy { sc ->
            when {
                !sc.cliFlag.isNullOrBlank() -> sc.cliFlag
                sc.kind == SidecarKind.VOCODER -> "--model-vocoder"
                else -> ""
            }
        }
        for ((flag, items) in groupedGeneric) {
            if (flag.isBlank() || !engineCapabilities.supportsFlag(flag)) continue
            val first = items.first()
            val hasCustomScale = first.supportsScaling && !first.scaledCliFlag.isNullOrBlank() &&
                items.any { (overrides.sidecarScales[it.filePath] ?: 1.0f) != 1.0f }
            if (hasCustomScale && engineCapabilities.supportsFlag(first.scaledCliFlag!!)) {
                val value = items.joinToString(",") { sc ->
                    val scale = overrides.sidecarScales[sc.filePath] ?: 1.0f
                    "${sc.filePath}:${"%.2f".format(java.util.Locale.US, scale)}"
                }
                add(first.scaledCliFlag); add(value)
            } else if (first.commaSeparated) {
                add(flag); add(items.joinToString(",") { it.filePath })
            } else {
                add(flag); add(first.filePath)
            }
            items.forEach { appliedLabels += it.label.ifBlank { it.fileName } }
        }
    }

    private fun buildCliArgs(
        model: ModelAsset,
        deviceArg: String?,
        backend: BackendType,
        specTypeValue: String?,
        draftModelPath: String?,
        mmprojPath: String?,
        draftMaxTokens: Int,
        draftPMin: Float?,
        loadMode: LoadMode,
        lazyMode: LazyMode,
        flashAttention: String,
        contextSize: Int,
        explicitContextOverride: Boolean,
        fitAuto: Boolean,
        fitTargetMiB: Int?,
        fitCtxSize: Int = 8192,
        forceNoHost: Boolean,
        forceNoMlock: Boolean = false,
        disableMoeCacheFit: Boolean = false,
        threads: Int,
        threadsBatch: Int,
        highPriorityDecode: Boolean = false,
        batchSize: Int,
        ubatchSize: Int,
        slotSaveDir: String?,
        sleepIdleSeconds: Int?,
        kvCacheTypeK: String?,
        kvCacheTypeV: String?,
        port: Int,
        host: String,
        apiKey: String?,
        customArgs: String,
        engineCapabilities: EngineCapabilities,
        extraCompanionArgs: List<String>,
    ): List<String> = buildList {
        add("-m"); add(model.primaryFilePath)
        add("--host"); add(host)
        add("--port"); add(port.toString())
        // Always pass -c so llama-server does not default to -c 0 (= full n_ctx_train, e.g. 424,960 on Qwen4-35B-A3B).
        // When --fit on is active, --fit-ctx stays the minimum floor while -c bounds the initial KV allocation.
        add("-c"); add(contextSize.toString())
        add("-t"); add(threads.toString())
        if (engineCapabilities.isProbed && engineCapabilities.supportsThreadsBatch && threadsBatch > threads) {
            add("-tb"); add(threadsBatch.toString())
        }
        if (engineCapabilities.isProbed && engineCapabilities.supportsBatchSize) {
            add("-b"); add(batchSize.toString())
        }
        if (engineCapabilities.isProbed && engineCapabilities.supportsUbatchSize) {
            add("-ub"); add(ubatchSize.toString())
        }
        add("--jinja")
        if (engineCapabilities.isProbed && engineCapabilities.supportsKvUnified) {
            add("--kv-unified")
        }
        if (engineCapabilities.isProbed && engineCapabilities.supportsCtxCheckpoints) {
            // Keep 2 KV checkpoints (instead of 16) to avoid wasting gigabytes on MoE / tight-RAM devices.
            add("--ctx-checkpoints"); add("2")
        }
        if (highPriorityDecode && engineCapabilities.supportsFlag("--prio")) {
            add("--prio"); add("2")
        }
        if (!slotSaveDir.isNullOrBlank() && engineCapabilities.isProbed && engineCapabilities.supportsSlotSavePath) {
            add("--slot-save-path"); add(slotSaveDir)
        }
        if (sleepIdleSeconds != null && sleepIdleSeconds > 0 && engineCapabilities.isProbed && engineCapabilities.supportsSleepIdleSeconds) {
            add("--sleep-idle-seconds"); add(sleepIdleSeconds.toString())
        }
        if (engineCapabilities.supportsLoadMode) {
            add("--load-mode"); add(loadMode.cliValue)
        }
        if (lazyMode != LazyMode.OFF && loadMode == LoadMode.MMAP && engineCapabilities.supportsLazyMode) {
            add("--lazy-mode"); add(lazyMode.cliValue)
        }
        // Adopt Mobiinfer's O_DIRECT UFS streaming when supported by the loaded llama-server binary.
        if (model.lazyDiskBytes > 0L && engineCapabilities.supportsFlag("--direct-io")) {
            add("--direct-io")
        }
        // Avoid CPU_REPACK anonymous heap duplication on large MoE models that exceed half of RAM.
        if (backend == BackendType.CPU && model.isMoe && engineCapabilities.supportsFlag("--no-repack")) {
            add("--no-repack")
        }
        if (deviceArg != null) {
            add("--device"); add(deviceArg)
        }
        // Keep mlock available on normal attempt; only pass --no-mlock during tenacity retry.
        if (forceNoMlock && engineCapabilities.supportsFlag("--no-mlock")) {
            add("--no-mlock")
        }
        if (fitAuto) {
            add("--fit"); add("on")
            if (fitTargetMiB != null && engineCapabilities.supportsFitTarget) {
                add("--fit-target"); add(fitTargetMiB.toString())
            }
            if (!explicitContextOverride && engineCapabilities.supportsFitCtx) {
                add("--fit-ctx"); add(minOf(contextSize, fitCtxSize).toString())
            }
        } else {
            add("-ngl"); add(if (backend == BackendType.CPU) "0" else "99")
        }
        if (!disableMoeCacheFit && model.isMoe && backend != BackendType.CPU && engineCapabilities.isProbed && engineCapabilities.supportsMoeCacheFit) {
            add("--moe-cache-fit")
        }
        if (forceNoHost && backend == BackendType.HEXAGON_HTP && engineCapabilities.supportsNoHost) {
            add("--no-host")
        }
        add("-fa"); add(flashAttention)
        if (!kvCacheTypeK.isNullOrBlank()) {
            add("-ctk"); add(kvCacheTypeK)
        }
        if (!kvCacheTypeV.isNullOrBlank()) {
            add("-ctv"); add(kvCacheTypeV)
        }
        if (!mmprojPath.isNullOrBlank() && engineCapabilities.supportsMmproj) {
            add("--mmproj"); add(mmprojPath)
        }
        if (extraCompanionArgs.isNotEmpty()) {
            addAll(extraCompanionArgs)
        }
        if (!specTypeValue.isNullOrBlank() && engineCapabilities.supportsSpecType) {
            add("--spec-type"); add(specTypeValue)
            if (!draftModelPath.isNullOrBlank() && engineCapabilities.supportsDraftModel) {
                add("-md"); add(draftModelPath)
                if (!fitAuto) {
                    add("-ngld"); add(if (backend == BackendType.CPU) "0" else "99")
                }
            }
            if (draftMaxTokens > 0 && engineCapabilities.supportsFlag("--spec-draft-n-max")) {
                add("--spec-draft-n-max"); add(draftMaxTokens.toString())
            }
            if (draftPMin != null && draftPMin > 0f && engineCapabilities.supportsFlag("--spec-draft-p-min")) {
                add("--spec-draft-p-min"); add(draftPMin.toString())
            }
        }
        if (!apiKey.isNullOrBlank()) {
            add("--api-key"); add(apiKey)
        }
        if (customArgs.isNotBlank()) {
            addAll(splitArgs(customArgs))
        }
    }

    private fun buildBadgeLabel(
        backend: BackendType,
        hardware: HardwareProfile,
        specTypeValue: String?,
        companionCount: Int,
    ): String {
        val hwLabel = when (backend) {
            BackendType.HEXAGON_HTP -> hardware.htpArch?.let { "HTP $it" } ?: "Hexagon NPU"
            BackendType.OPENCL_ADRENO -> "Adreno OpenCL"
            BackendType.VULKAN -> when (hardware.gpuVendor) {
                GpuVendor.ARM_MALI -> "Vulkan Mali"
                GpuVendor.GOOGLE_TENSOR -> "Vulkan Tensor"
                else -> "Vulkan"
            }
            BackendType.CPU, BackendType.AUTO -> if (hardware.isSnapdragon8Elite) "Oryon CPU" else "CPU"
        }
        val specLabel = specTypeValue?.takeIf { it.isNotBlank() && it != "none" }
            ?.let { EngineCapabilities.formatSpecDisplayName(it) }
        return buildList {
            add(hwLabel)
            if (specLabel != null) add(specLabel)
            if (companionCount > 0) add("+$companionCount")
        }.joinToString(" · ")
    }

    private fun buildReasonSummary(
        backend: BackendType,
        hardware: HardwareProfile,
        model: ModelAsset,
        specTypeValue: String?,
        appliedCompanions: List<String>,
        lazyMode: LazyMode,
        fitAuto: Boolean,
    ): String {
        val parts = mutableListOf<String>()
        when (backend) {
            BackendType.HEXAGON_HTP -> parts += "${model.quantKind.name} 量子化に最適な Hexagon NPU を自動選択"
            BackendType.OPENCL_ADRENO -> parts += "${model.quantLabel.ifBlank { model.quantKind.name }} 混在量子化のため Adreno OpenCL を自動選択"
            BackendType.VULKAN -> parts += "${hardware.gpuName.ifBlank { "Vulkan GPU" }} を自動選択"
            BackendType.CPU, BackendType.AUTO -> parts += "互換性優先のため ARM64 CPU を自動選択"
        }
        if (lazyMode == LazyMode.ON) parts += "UFS遅延読込"
        if (fitAuto) parts += "RAM+GPU自動配置(--fit)"
        specTypeValue?.takeIf { it.isNotBlank() && it != "none" }?.let { st ->
            parts += "${EngineCapabilities.formatSpecDisplayName(st)} ($st) を適用"
        }
        if (appliedCompanions.isNotEmpty()) {
            parts += "連携: ${appliedCompanions.joinToString(", ")}"
        }
        return parts.joinToString(" / ")
    }

    internal fun splitArgs(raw: String): List<String> {
        val result = mutableListOf<String>()
        val current = StringBuilder()
        var quote: Char? = null
        for (ch in raw.trim()) {
            when {
                quote != null && ch == quote -> quote = null
                quote == null && (ch == '"' || ch == '\'') -> quote = ch
                quote == null && ch.isWhitespace() -> if (current.isNotEmpty()) {
                    result += current.toString()
                    current.clear()
                }
                else -> current.append(ch)
            }
        }
        if (current.isNotEmpty()) result += current.toString()
        return result
    }
}
