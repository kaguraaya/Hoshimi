package com.acgcompass.data.update

import android.content.Context
import android.content.pm.PackageInstaller
import com.acgcompass.core.common.ApplicationScope
import com.acgcompass.core.common.runCatchingCancellable
import com.acgcompass.data.datastore.SettingsDataStore
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** 更新的进度，关于页和提示框都按它显示。 */
sealed interface UpdateState {
    data object Idle : UpdateState
    data object Checking : UpdateState
    data class UpToDate(val latest: AppVersion) : UpdateState
    data class Available(val candidate: UpdateCandidate) : UpdateState
    data class Downloading(val candidate: UpdateCandidate, val done: Long, val total: Long) : UpdateState

    /** 安装包已核对，等用户在系统设置里允许本应用安装应用。 */
    data class NeedsPermission(val candidate: UpdateCandidate) : UpdateState

    /** 已交给系统安装器；装完应用会被系统关闭。 */
    data class Installing(val candidate: UpdateCandidate) : UpdateState

    /** [candidate] 不为空时可以重试或到网页下载。 */
    data class Failed(val message: String, val candidate: UpdateCandidate?) : UpdateState
}

/** 这个状态对应的新版本；没有可装的新版本时为 null。 */
fun UpdateState.candidateOrNull(): UpdateCandidate? = when (this) {
    is UpdateState.Available -> candidate
    is UpdateState.Downloading -> candidate
    is UpdateState.NeedsPermission -> candidate
    is UpdateState.Installing -> candidate
    is UpdateState.Failed -> candidate
    else -> null
}

/** 哪些构建会检查更新、当前版本是多少。 */
data class UpdateConfig(val enabled: Boolean, val currentVersionName: String)

/**
 * 应用内更新：打开应用时查本项目 GitHub 上的最新发布；用户点「更新」后下载、核对、交给系统安装器。
 *
 * 安全核对分三层：发布信息（[ReleaseParser]：标签、文件名、地址、大小、有没有 SHA-256）、下载
 * （[UpdateHttp]：只连允许的域名，大小和 SHA-256 必须一致）、安装包本身（[installProblem]：包名、版本、签名）。
 */
@Suppress("TooManyFunctions", "LongParameterList")
@Singleton
class AppUpdateManager @Inject constructor(
    @ApplicationContext private val context: Context,
    private val settings: SettingsDataStore,
    private val http: UpdateHttp,
    private val endpoints: UpdateEndpoints,
    private val inspector: ApkInspector,
    private val installer: UpdateInstaller,
    private val config: UpdateConfig,
    @ApplicationScope private val scope: CoroutineScope,
) {
    private val _state = MutableStateFlow<UpdateState>(UpdateState.Idle)
    val state: StateFlow<UpdateState> = _state.asStateFlow()

    private val _prompt = MutableStateFlow(false)

    /** 根部要不要弹更新提示框（自动检查发现新版本、或用户在关于页点了检查且有新版本）。 */
    val prompt: StateFlow<Boolean> = _prompt.asStateFlow()

    private val _manualResult = MutableSharedFlow<String>(extraBufferCapacity = 1)

    /** 用户手动点检查、又没有新版本可装时的一句结果，由关于页弹提示条；页面不在时直接丢掉。 */
    val manualResult: SharedFlow<String> = _manualResult.asSharedFlow()

    val autoCheck: Flow<Boolean> = settings.appUpdateAutoCheck
    val lastCheck: Flow<Pair<Long, String>?> = settings.appUpdateLastCheck

    /** 这个构建会不会检查更新（预览包、调试包不检查）。 */
    val supported: Boolean get() = config.enabled

    private var work: Job? = null
    private val checkLock = Mutex()
    private var verifiedApk: File? = null

    private val updateDir: File get() = File(context.cacheDir, "app-update")

    /** 进入应用时调用：清掉上次留下的安装包，开着自动检查就查一次。 */
    fun checkOnLaunch() {
        launchCheck(userInitiated = false) {
            // 等着允许安装或正在安装时，留着已核对的安装包（从桌面再进来也算进入应用）。
            val keepApk = _state.value.let { it is UpdateState.NeedsPermission || it is UpdateState.Installing }
            if (!keepApk) withContext(Dispatchers.IO) { updateDir.listFiles()?.forEach { it.delete() } }
            settings.appUpdateAutoCheck.first()
        }
    }

    /** 回到前台时调用：等着允许安装的话接着装；离上次检查超过 [RECHECK_AFTER_MS] 就再查一次。 */
    fun onAppResumed() {
        val current = _state.value
        if (current is UpdateState.NeedsPermission && installer.canInstall()) {
            scope.launch { installVerified(current.candidate) }
            return
        }
        launchCheck(userInitiated = false) {
            val last = settings.appUpdateLastCheck.first()?.first
            last != null && System.currentTimeMillis() - last > RECHECK_AFTER_MS && settings.appUpdateAutoCheck.first()
        }
    }

    /** 关于页的「检查新版本」。 */
    fun checkNow() {
        launchCheck(userInitiated = true) { true }
    }

    /**
     * 检查一个接一个地跑（[checkLock]）：进入应用和回到前台同时触发时，后一个等前一个查完、看到刚记下的检查时间就不再查；
     * 用户手动点的检查也不会因为自动检查还没收尾而被丢掉。
     */
    private fun launchCheck(userInitiated: Boolean, shouldCheck: suspend () -> Boolean) {
        if (!config.enabled) return
        scope.launch {
            checkLock.withLock {
                if (work?.isActive != true && shouldCheck()) check(userInitiated)
            }
        }
    }

    fun setAutoCheck(enabled: Boolean) {
        scope.launch { settings.setAppUpdateAutoCheck(enabled) }
    }

    private suspend fun check(userInitiated: Boolean) {
        val busy = _state.value
        val working = busy is UpdateState.Downloading || busy is UpdateState.Installing ||
            busy is UpdateState.NeedsPermission
        if (working) return
        _state.value = UpdateState.Checking
        when (val result = fetchCheck()) {
            is ReleaseCheck.UpToDate -> {
                finishCheck(UpdateState.UpToDate(result.latest), "已是最新（最新发布 ${result.latest}）")
                if (userInitiated) _manualResult.tryEmit("已是最新版本")
            }
            is ReleaseCheck.Rejected -> {
                finishCheck(UpdateState.Failed(result.reason, null), "没有可用的更新：${result.reason}")
                if (userInitiated) _manualResult.tryEmit(result.reason)
            }
            is ReleaseCheck.Available -> {
                val prompt = userInitiated || settings.appUpdateSkippedTag.first() != result.candidate.tag
                finishCheck(UpdateState.Available(result.candidate), "发现新版本 ${result.candidate.version}", prompt)
            }
        }
    }

    /** 查 GitHub 并判断；查不了（网络、版本号）也折成 [ReleaseCheck.Rejected]，原因给用户看。 */
    private suspend fun fetchCheck(): ReleaseCheck {
        val current = AppVersion.parseName(config.currentVersionName)
            ?: return ReleaseCheck.Rejected("当前版本号看不懂：${config.currentVersionName}")
        return try {
            ReleaseParser.parse(http.fetchLatestRelease(), current, endpoints)
        } catch (e: UpdateException) {
            ReleaseCheck.Rejected("检查失败：${e.message}")
        }
    }

    /** 先记下检查结果，再更新状态：看到新状态时，检查时间已经记好。 */
    private suspend fun finishCheck(state: UpdateState, summary: String, prompt: Boolean = false) {
        settings.setAppUpdateLastCheck(System.currentTimeMillis(), summary)
        if (prompt) _prompt.value = true
        _state.value = state
    }

    /** 提示框或关于页点「更新」：下载、核对、安装。 */
    fun startUpdate(candidate: UpdateCandidate) {
        if (work?.isActive == true) return
        _prompt.value = true
        work = scope.launch { downloadAndInstall(candidate) }
    }

    /** 取消下载；状态在下载协程收尾时改回「有新版本」（见 [downloadAndInstall]），免得进度回调晚到又改回下载中。 */
    fun cancelDownload() {
        if (_state.value is UpdateState.Downloading) work?.cancel()
    }

    /** 关于页点「更新到 x」：弹出提示框（看更新说明、再决定）。 */
    fun showPrompt() {
        if (_state.value.candidateOrNull() != null) _prompt.value = true
    }

    /** 「以后再说」：这次不再弹，下次打开应用还会提示。 */
    fun dismissPrompt() {
        _prompt.value = false
    }

    /** 「跳过这个版本」。 */
    fun skip(candidate: UpdateCandidate) {
        _prompt.value = false
        scope.launch { settings.setAppUpdateSkippedTag(candidate.tag) }
    }

    /** 提示框「去允许」：打开系统设置，回来后由 [onAppResumed] 接着装。 */
    fun openInstallPermissionSettings(activityContext: Context) {
        installer.openInstallPermissionSettings(activityContext)
    }

    private suspend fun downloadAndInstall(candidate: UpdateCandidate) {
        val apk = File(updateDir, candidate.apkName)
        try {
            _state.value = UpdateState.Downloading(candidate, 0, candidate.sizeBytes)
            withContext(Dispatchers.IO) { updateDir.mkdirs() }
            http.download(candidate, apk) { done, total ->
                _state.value = UpdateState.Downloading(candidate, done, total)
            }
            val problem = withContext(Dispatchers.IO) {
                installProblem(inspector.inspect(apk), inspector.installed(), candidate)
            }
            if (problem != null) {
                apk.delete()
                _state.value = UpdateState.Failed(problem, candidate)
                return
            }
            verifiedApk = apk
            installVerified(candidate)
        } catch (e: CancellationException) {
            apk.delete()
            if (_state.value is UpdateState.Downloading) _state.value = UpdateState.Available(candidate)
            throw e
        } catch (e: UpdateException) {
            apk.delete()
            _state.value = UpdateState.Failed(e.message.orEmpty(), candidate)
        }
    }

    private suspend fun installVerified(candidate: UpdateCandidate) {
        val apk = verifiedApk?.takeIf { it.exists() }
        if (apk == null) {
            _state.value = UpdateState.Failed("安装包不见了，请重新下载", candidate)
            return
        }
        if (!installer.canInstall()) {
            _state.value = UpdateState.NeedsPermission(candidate)
            return
        }
        _state.value = UpdateState.Installing(candidate)
        val error = withContext(Dispatchers.IO) { runCatchingCancellable { installer.install(apk) }.exceptionOrNull() }
        if (error != null) {
            _state.value = UpdateState.Failed("交给系统安装器失败：${error.message ?: error.javaClass.simpleName}", candidate)
        }
    }

    /** 系统安装器的结果（[UpdateInstallReceiver]）。成功时应用一般已被系统关闭，收不到这里。 */
    fun onInstallStatus(status: Int, message: String?) {
        val candidate = (_state.value as? UpdateState.Installing)?.candidate
        _state.value = when (status) {
            PackageInstaller.STATUS_SUCCESS -> UpdateState.Idle.also { _prompt.value = false }
            PackageInstaller.STATUS_FAILURE_ABORTED -> UpdateState.Failed("已取消安装", candidate)
            PackageInstaller.STATUS_FAILURE_STORAGE -> UpdateState.Failed("手机存储空间不够，安装没有完成", candidate)
            PackageInstaller.STATUS_FAILURE_CONFLICT, PackageInstaller.STATUS_FAILURE_INCOMPATIBLE ->
                UpdateState.Failed("系统拒绝安装：和已装的应用不兼容（${message.orEmpty()}）", candidate)
            else -> UpdateState.Failed("安装没有完成${message?.let { "：$it" }.orEmpty()}", candidate)
        }
    }

    private companion object {
        /** 应用一直留在后台、回到前台时，离上次检查超过 12 小时就再查一次。 */
        const val RECHECK_AFTER_MS = 12L * 60 * 60 * 1000
    }
}
