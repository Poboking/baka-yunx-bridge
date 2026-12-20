package com.yunx.app.rpc

import com.yunx.app.APP_VERSION
import com.yunx.app.AppContext
import com.yunx.app.data.db.AppDatabase
import com.yunx.app.data.network.BaiduApi
import com.yunx.app.data.network.BaiduConstants
import com.yunx.app.data.network.C139Api
import com.yunx.app.data.network.C139Constants
import com.yunx.app.data.network.GuangYaApi
import com.yunx.app.data.network.GuangYaConstants
import com.yunx.app.data.network.ILanzouApi
import com.yunx.app.data.network.ILanzouConstants
import com.yunx.app.data.network.Pan115Api
import com.yunx.app.data.network.Pan115Constants
import com.yunx.app.data.network.Pan123Api
import com.yunx.app.data.network.Pan123Constants
import com.yunx.app.data.network.QuarkApi
import com.yunx.app.data.network.QuarkConstants
import com.yunx.app.data.network.ShareLinkParser
import com.yunx.app.data.network.SharePlatform
import com.yunx.app.data.network.UCApi
import com.yunx.app.data.network.UCConstants
import com.yunx.app.data.network.XunleiApi
import com.yunx.app.data.network.XunleiConstants
import com.yunx.app.data.network.model.DownloadLink
import com.yunx.app.data.network.model.ShareFile
import com.yunx.app.data.network.model.ShareSession
import com.yunx.app.data.repository.BaiduAccountRepository
import com.yunx.app.data.repository.BaiduResolveRepository
import com.yunx.app.data.repository.C139AccountRepository
import com.yunx.app.data.repository.C139ResolveRepository
import com.yunx.app.data.repository.GuangYaAccountRepository
import com.yunx.app.data.repository.GuangYaResolveRepository
import com.yunx.app.data.repository.ILanzouAccountRepository
import com.yunx.app.data.repository.ILanzouResolveRepository
import com.yunx.app.data.repository.Pan115AccountRepository
import com.yunx.app.data.repository.Pan115ResolveRepository
import com.yunx.app.data.repository.Pan123AccountRepository
import com.yunx.app.data.repository.Pan123ResolveRepository
import com.yunx.app.data.repository.QuarkAccountRepository
import com.yunx.app.data.repository.QuarkResolveRepository
import com.yunx.app.data.repository.ShareResolveRepository
import com.yunx.app.data.repository.UCAccountRepository
import com.yunx.app.data.repository.UCResolveRepository
import com.yunx.app.data.repository.XunleiAccountRepository
import com.yunx.app.data.repository.XunleiResolveRepository
import com.yunx.app.util.Log
import com.yunx.app.util.LogRedactor
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * `--baka-rpc` 的业务层：把主启动器的 `hello / status / connect / resolve / direct / cleanup`
 * 映射到上游既有的账号仓库、解析仓库与登录界面。解析/登录/加密落库全部复用上游实现。
 */
internal class BakaRpcService {

    private fun JSONObject.stringOrNull(key: String): String? {
        if (!has(key) || isNull(key)) return null
        return optString(key).trim().takeIf { it.isNotEmpty() }
    }

    private val db: AppDatabase by lazy { AppDatabase.get() }
    private val quarkApi: QuarkApi by lazy { QuarkApi() }
    private val ucApi: UCApi by lazy { UCApi() }
    private val baiduApi: BaiduApi by lazy { BaiduApi() }
    private val pan123Api: Pan123Api by lazy { Pan123Api() }

    internal val quarkAccountRepository: QuarkAccountRepository by lazy {
        QuarkAccountRepository(db.quarkAccountDao(), quarkApi)
    }
    internal val ucAccountRepository: UCAccountRepository by lazy {
        UCAccountRepository(db.ucAccountDao(), ucApi)
    }
    internal val baiduAccountRepository: BaiduAccountRepository by lazy {
        BaiduAccountRepository(db.baiduAccountDao(), baiduApi)
    }
    internal val pan123AccountRepository: Pan123AccountRepository by lazy {
        Pan123AccountRepository(db.pan123AccountDao(), pan123Api)
    }

    private val xunleiApi: XunleiApi by lazy { XunleiApi() }
    private val c139Api: C139Api by lazy { C139Api() }
    private val pan115Api: Pan115Api by lazy { Pan115Api() }
    private val guangyaApi: GuangYaApi by lazy { GuangYaApi() }
    private val ilanzouApi: ILanzouApi by lazy { ILanzouApi() }
    internal val xunleiAccountRepository: XunleiAccountRepository by lazy {
        XunleiAccountRepository(db.xunleiAccountDao(), xunleiApi)
    }
    internal val c139AccountRepository: C139AccountRepository by lazy {
        C139AccountRepository(db.c139AccountDao())
    }
    internal val pan115AccountRepository: Pan115AccountRepository by lazy {
        Pan115AccountRepository(db.pan115AccountDao(), pan115Api)
    }
    internal val guangyaAccountRepository: GuangYaAccountRepository by lazy {
        GuangYaAccountRepository(db.guangyaAccountDao(), guangyaApi)
    }
    internal val ilanzouAccountRepository: ILanzouAccountRepository by lazy {
        ILanzouAccountRepository(db.ilanzouAccountDao(), ilanzouApi)
    }

    private val xunleiResolveRepository: XunleiResolveRepository by lazy {
        XunleiResolveRepository(
            api = xunleiApi,
            accountProvider = { xunleiAccountRepository.getAccount()?.accessToken },
            deviceIdProvider = { xunleiAccountRepository.getAccount()?.deviceId },
            captchaProvider = { xunleiAccountRepository.getAccount()?.captchaToken },
            refreshProvider = {
                val acc = xunleiAccountRepository.getAccount()
                if (acc == null || acc.refreshToken.isBlank()) null
                else xunleiApi.refreshToken(acc.refreshToken, acc.deviceId, acc.authType)?.also { (at, nrt) ->
                    xunleiAccountRepository.updateTokens(at, nrt)
                }
            }
        ).also { repo ->
            repo.accountByTokenProvider = { token ->
                xunleiAccountRepository.getAccounts().firstOrNull { it.accessToken == token }
            }
        }
    }
    private val c139ResolveRepository: C139ResolveRepository by lazy { C139ResolveRepository(c139Api) }
    private val pan115ResolveRepository: Pan115ResolveRepository by lazy { Pan115ResolveRepository(pan115Api) }
    private val guangyaResolveRepository: GuangYaResolveRepository by lazy {
        guangyaApi.deviceIdProvider = { guangyaAccountRepository.cachedDeviceId() }
        GuangYaResolveRepository(
            api = guangyaApi,
            tokenProvider = { guangyaAccountRepository.ensureAccessToken() }
        )
    }
    private val ilanzouResolveRepository: ILanzouResolveRepository by lazy {
        ILanzouResolveRepository(ilanzouApi, ilanzouAccountRepository)
    }

    private val quarkResolveRepository: QuarkResolveRepository by lazy { QuarkResolveRepository(quarkApi) }
    private val ucResolveRepository: UCResolveRepository by lazy { UCResolveRepository(ucApi) }
    private val baiduResolveRepository: BaiduResolveRepository by lazy { BaiduResolveRepository(baiduApi) }
    private val pan123ResolveRepository: Pan123ResolveRepository by lazy {
        Pan123ResolveRepository(api = pan123Api, tokenProvider = { pan123AccountRepository.getAccount()?.accessToken })
    }

    /** resolve 之后的分享状态（同一伴随进程内 direct 复用，避免重复请求 token/列表）。 */
    private data class ResolvedShare(
        val provider: String,
        val shareUrl: String,
        val session: ShareSession,
        val files: Map<String, ShareFile>
    )

    private val resolvedShares = LinkedHashMap<String, ResolvedShare>()

    /** 待清理的云端临时目录：登记即落盘（见 [PendingCleanupStore]），清理完成才移除。 */
    private val cleanupStore: PendingCleanupStore by lazy {
        PendingCleanupStore(File(AppContext.filesDir, "pending-cleanups.json"))
    }
    private val pendingCleanups = LinkedHashMap<String, PendingCleanup>()
    private var pendingLoaded = false

    private fun ensurePendingLoaded() {
        if (pendingLoaded) return
        pendingLoaded = true
        for (item in cleanupStore.load()) {
            pendingCleanups["${item.provider}|${item.dirFid}"] = item
        }
    }

    private fun registerPendingCleanup(provider: String, dirFid: String) {
        ensurePendingLoaded()
        pendingCleanups["$provider|$dirFid"] = PendingCleanup(provider, dirFid)
        cleanupStore.save(pendingCleanups.values.toList())
    }

    suspend fun dispatch(op: String, body: JSONObject): JSONObject = when (op) {
        "hello" -> BakaRpcProtocol.helloFields(APP_VERSION)
        "status" -> status()
        "connect" -> connect(body)
        "resolve" -> resolve(body)
        "direct" -> direct(body)
        "cleanup" -> cleanup()
        else -> throw RpcException(RpcCodes.UNSUPPORTED, "暂不支持此操作", "op=${op.take(64)}")
    }

    // ---------- hello / status ----------

    private suspend fun status(): JSONObject = coroutineScope {
        val statuses = RPC_CAPS.map { provider ->
            async(Dispatchers.IO) { provider to providerStatus(provider) }
        }.awaitAll()
        val array = JSONArray()
        statuses.forEach { (id, state) ->
            array.put(JSONObject().put("id", id).put("status", state))
        }
        // 启动器已知但本助手尚未支持的平台也要回一项 unavailable：
        // 否则启动器按默认「disconnected」显示，会给出一个点了必然失败的「登录」按钮。
        array.put(JSONObject().put("id", "aliyun").put("status", "unavailable"))
        JSONObject().put("providers", array)
    }

    private suspend fun providerStatus(provider: String): String {
        val hasAccount = runCatching { accountExists(provider) }.getOrDefault(false)
        if (!hasAccount) return "disconnected"
        val validated: Boolean? = try {
            withTimeoutOrNull(STATUS_VALIDATE_TIMEOUT_MS) { validateCredential(provider) }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Throwable) {
            null
        }
        // 网络异常/超时无法判定时按已登录处理：离线时不应误导用户去重新登录。
        return when (validated) {
            true -> "connected"
            false -> "expired"
            null -> "connected"
        }
    }

    private suspend fun accountExists(provider: String): Boolean = when (provider) {
        "quark" -> quarkAccountRepository.getAccount() != null
        "uc" -> ucAccountRepository.getAccount() != null
        "baidu" -> baiduAccountRepository.getAccount() != null
        "pan123" -> pan123AccountRepository.getAccount() != null
        "xunlei" -> xunleiAccountRepository.getAccount() != null
        "c139" -> c139AccountRepository.getAccount() != null
        "pan115" -> pan115AccountRepository.getAccount() != null
        "guangya" -> guangyaAccountRepository.getAccount() != null
        "ilanzou" -> ilanzouAccountRepository.getAccount() != null
        else -> false
    }

    private suspend fun validateCredential(provider: String): Boolean = when (provider) {
        "quark" -> {
            val cookie = quarkAccountRepository.getFreshCookie() ?: return false
            quarkApi.fetchNickname(cookie) != null
        }

        "uc" -> {
            val cookie = ucAccountRepository.getFreshCookie() ?: return false
            ucApi.fetchNickname(cookie) != null
        }

        "baidu" -> {
            val cookie = baiduAccountRepository.getAccount()?.cookie?.takeIf { it.isNotBlank() } ?: return false
            baiduApi.fetchNickname(cookie) != null
        }

        "pan123" -> {
            val token = pan123AccountRepository.getAccount()?.accessToken?.takeIf { it.isNotBlank() } ?: return false
            pan123Api.fetchNickname(token) != null
        }

        "xunlei" -> xunleiAccountRepository.getAccount()?.accessToken?.isNotBlank() == true

        "c139" -> {
            val account = c139AccountRepository.getAccount() ?: return false
            account.cookie.isNotBlank() || account.authorization.isNotBlank()
        }

        "pan115" -> pan115AccountRepository.validate()

        "guangya" -> guangyaAccountRepository.ensureAccessToken() != null

        "ilanzou" -> ilanzouAccountRepository.ensureAppToken() != null

        else -> false
    }

    // ---------- connect ----------

    private suspend fun connect(body: JSONObject): JSONObject {
        val provider = requireProvider(body.stringOrNull("provider"))
        val ok = BakaRpcLogin.show(provider, this, CONNECT_TIMEOUT_MS)
        if (!ok) {
            throw RpcException(RpcCodes.AUTH_REQUIRED, "登录未完成", "provider=$provider result=cancelled_or_timeout")
        }
        return JSONObject()
    }

    // ---------- resolve ----------

    /**
     * 递归展开分享目录树，返回全部文件（含子目录里的文件）。
     * 网盘游戏资源经常整包放在多层文件夹里，只列根目录会让启动器以为「没有可下载的文件」；
     * 对不可达的子目录降级跳过，不因单个坏目录让整条分享解析失败。
     */
    private suspend fun collectShareFiles(
        repo: ShareResolveRepository,
        session: ShareSession,
        provider: String,
        credential: String,
        shareUrl: String
    ): List<ShareFile> {
        val rootFid = defaultRootFid(provider)
        val root = repo.listFiles(session, rootFid, credential).getOrElse { throw it }
        val result = LinkedHashMap<String, ShareFile>()
        val queue = ArrayDeque<Pair<String, Int>>()
        val seenDirs = HashSet<String>()
        fun absorb(files: List<ShareFile>, depth: Int) {
            for (file in files) {
                val key = file.fid.ifBlank { "${file.pdirFid}/${file.fname}" }
                result.putIfAbsent(key, file)
                if (file.isdir && depth < MAX_RESOLVE_DEPTH && seenDirs.size < MAX_RESOLVE_FOLDERS) {
                    if (seenDirs.add(file.fid)) queue.add(file.fid to (depth + 1))
                }
            }
        }
        absorb(root, 0)
        while (queue.isNotEmpty() && result.size < MAX_RESOLVE_FILES) {
            val (dirFid, depth) = queue.removeFirst()
            val children = repo.listFiles(session, dirFid, credential).getOrNull() ?: continue
            absorb(children, depth)
        }
        if (result.isEmpty()) {
            throw RpcException(
                RpcCodes.PARSE_FAILED,
                "分享里没有可下载的文件",
                "provider=$provider url=${LogRedactor.url(shareUrl)}"
            )
        }
        return result.values.toList()
    }

    private suspend fun resolve(body: JSONObject): JSONObject {
        val provider = requireProvider(body.stringOrNull("provider"))
        val shareUrl = body.stringOrNull("shareUrl")
            ?: throw RpcException(RpcCodes.PARSE_FAILED, "请求参数不完整", "缺少 shareUrl")
        val passcode = body.stringOrNull("passcode")
        val credential = requireCredential(provider)
        requirePlatformMatch(provider, shareUrl)

        val repo = resolveRepository(provider)
        val session = repo.createSession(shareUrl, passcode, credential).getOrElse { throw it }
        val files = collectShareFiles(repo, session, provider, credential, shareUrl)
        rememberShare(provider, shareUrl, session, files)

        val entries = JSONArray()
        for (file in files) {
            val entry = JSONObject()
                .put("entryId", file.fid)
                .put("name", file.fname)
                .put(
                    "size",
                    if (file.isdir || file.fsize <= 0L) JSONObject.NULL else file.fsize
                )
                .put("isDir", file.isdir)
            entries.put(entry)
        }
        return JSONObject().put("entries", entries)
    }

    // ---------- direct ----------

    private suspend fun direct(body: JSONObject): JSONObject {
        val provider = requireProvider(body.stringOrNull("provider"))
        val entryId = (body.stringOrNull("entryId") ?: body.stringOrNull("fileId"))
            ?: throw RpcException(RpcCodes.PARSE_FAILED, "请求参数不完整", "缺少 entryId/fileId")
        val shareUrl = body.stringOrNull("shareUrl")
        val credential = requireCredential(provider)

        val share = findOrResolveShare(provider, entryId, shareUrl, credential)
        val file = share.files[entryId]
            ?: throw RpcException(
                RpcCodes.PARSE_FAILED,
                "分享里没有这个文件",
                "provider=$provider entryId=${entryId.take(128)}"
            )
        if (file.isdir) {
            throw RpcException(
                RpcCodes.PARSE_FAILED,
                "无法下载文件夹",
                "provider=$provider entryId=${entryId.take(128)}"
            )
        }

        val link = fetchDirectLink(provider, share, file, credential)
        val url = link.downloadUrl.trim()
        if (!url.startsWith("https://") && !url.startsWith("http://")) {
            throw RpcException(RpcCodes.PARSE_FAILED, "网盘链接解析失败", "provider=$provider direct 未返回合法直链")
        }

        val headers = JSONObject()
        buildDownloadHeaders(provider, credential, link).forEach { (name, value) -> headers.put(name, value) }
        return JSONObject()
            .put("url", url)
            .put("headers", headers)
            .put("expiresAtMs", JSONObject.NULL)
    }

    private suspend fun fetchDirectLink(
        provider: String,
        share: ResolvedShare,
        file: ShareFile,
        credential: String
    ): DownloadLink {
        // 夸克优先免转存（与上游默认设置一致）：不建临时目录、不留转存残留；
        // 个别分享类型服务端仍要求先转存时回退既有转存链路，并登记 cleanupDirFid。
        if (provider == "quark") {
            // 上游仓库方法本身已返回 Result<DownloadLink>，不要再包一层 runCatching。
            val noSave: Result<DownloadLink> =
                quarkResolveRepository.getShareDownloadLinkWithoutSave(share.session, file, credential)
            val direct: DownloadLink? = noSave.getOrNull()
            if (direct != null) return direct
            val link: DownloadLink = quarkResolveRepository
                .getShareDownloadLink(share.session, file, credential, false)
                .getOrElse { throw it }
            link.cleanupDirFid?.takeIf { it.isNotBlank() }?.let { dirFid ->
                registerPendingCleanup("quark", dirFid)
            }
            return link
        }
        val result: Result<DownloadLink> = when (provider) {
            "uc" -> ucResolveRepository.getShareDownloadLink(share.session, file, credential, false)
            "pan123" -> pan123ResolveRepository.getShareDownloadLink(share.session, file, credential, false)
            "baidu" -> baiduResolveRepository.getShareDownloadLink(share.session, file, credential, false)
            "xunlei" -> xunleiResolveRepository.getShareDownloadLink(share.session, file, credential, false)
            "c139" -> c139ResolveRepository.getShareDownloadLink(share.session, file, credential, false)
            "pan115" -> pan115ResolveRepository.getShareDownloadLink(share.session, file, credential, false)
            "guangya" -> guangyaResolveRepository.getShareDownloadLink(share.session, file, credential, false)
            "ilanzou" -> ilanzouResolveRepository.getShareDownloadLink(share.session, file, credential, false)
            else -> throw RpcException(RpcCodes.UNSUPPORTED, "暂不支持这个网盘", "provider=$provider")
        }
        val link = result.getOrElse { throw it }
        link.cleanupDirFid?.takeIf { it.isNotBlank() }?.let { dirFid ->
            registerPendingCleanup(provider, dirFid)
        }
        return link
    }

    private suspend fun findOrResolveShare(
        provider: String,
        entryId: String,
        shareUrl: String?,
        credential: String
    ): ResolvedShare {
        if (shareUrl != null) {
            resolvedShares[shareKey(provider, shareUrl)]?.let { cached ->
                if (cached.files.containsKey(entryId)) return cached
            }
        }
        resolvedShares.values.lastOrNull { it.provider == provider && it.files.containsKey(entryId) }
            ?.let { return it }

        if (shareUrl != null) {
            requirePlatformMatch(provider, shareUrl)
            val repo = resolveRepository(provider)
            val session = repo.createSession(shareUrl, null, credential).getOrElse { throw it }
            val files = collectShareFiles(repo, session, provider, credential, shareUrl)
            val share = rememberShare(provider, shareUrl, session, files)
            if (share.files.containsKey(entryId)) return share
        }
        throw RpcException(
            RpcCodes.PARSE_FAILED,
            "分享里没有这个文件",
            "provider=$provider entryId=${entryId.take(128)}"
        )
    }

    private fun rememberShare(
        provider: String,
        shareUrl: String,
        session: ShareSession,
        files: List<ShareFile>
    ): ResolvedShare {
        val share = ResolvedShare(
            provider = provider,
            shareUrl = shareUrl,
            session = session,
            files = files.associateBy { it.fid }
        )
        resolvedShares[shareKey(provider, shareUrl)] = share
        while (resolvedShares.size > MAX_CACHED_SHARES) {
            val oldest = resolvedShares.keys.firstOrNull() ?: break
            resolvedShares.remove(oldest)
        }
        return share
    }

    // ---------- cleanup ----------

    private suspend fun cleanup(): JSONObject {
        ensurePendingLoaded()
        for (item in pendingCleanups.values.toList()) {
            val key = "${item.provider}|${item.dirFid}"
            // 凭证现场从账号仓库取（不落盘、不把过期 cookie 留在队列里）；拿不到就先留着，
            // 等用户重新登录后的下一次 cleanup 再清。
            val credential = runCatching { freshCredential(item.provider) }.getOrNull()
            if (credential.isNullOrBlank()) continue
            try {
                when (item.provider) {
                    "quark" -> quarkResolveRepository.cleanupTempDir(item.dirFid, credential)
                    "uc" -> ucResolveRepository.cleanupTempDir(item.dirFid, credential)
                    "baidu" -> baiduResolveRepository.cleanupTempDir(item.dirFid, credential)
                    "pan123" -> pan123ResolveRepository.cleanupTempDir(item.dirFid, credential)
                    "xunlei" -> xunleiResolveRepository.cleanupTempDir(item.dirFid, credential)
                    "c139" -> c139ResolveRepository.cleanupTempDir(item.dirFid, credential)
                    "pan115" -> pan115ResolveRepository.cleanupTempDir(item.dirFid, credential)
                    "guangya" -> guangyaResolveRepository.cleanupTempDir(item.dirFid, credential)
                    "ilanzou" -> ilanzouResolveRepository.cleanupTempDir(item.dirFid, credential)
                }
            } catch (e: CancellationException) {
                // 退出/超时取消：条目保持在磁盘队列里，下次继续清。
                throw e
            } catch (_: Throwable) {
                // 清理失败不阻断主流程，也不能把凭证写进日志。
                runCatching { Log.w("BakaRpc", "cleanup 失败: provider=${item.provider}") }
            }
            // 尝试已返回才从队列移除并落盘：清理中途被硬杀时条目仍在，下次会重试。
            pendingCleanups.remove(key)
            cleanupStore.save(pendingCleanups.values.toList())
        }
        return JSONObject()
    }

    // ---------- helpers ----------

    private fun requireProvider(raw: String?): String {
        val provider = raw?.trim()?.lowercase().orEmpty()
        if (provider !in RPC_CAPS) {
            throw RpcException(RpcCodes.UNSUPPORTED, "暂不支持这个网盘", "provider=${raw?.take(32)}")
        }
        return provider
    }

    private suspend fun requireCredential(provider: String): String {
        val credential = freshCredential(provider)
        if (credential.isNullOrBlank()) {
            throw RpcException(
                RpcCodes.AUTH_REQUIRED,
                "请先登录${platformName(provider)}",
                "provider=$provider 未找到已保存的登录凭证"
            )
        }
        return credential
    }

    private suspend fun freshCredential(provider: String): String? = when (provider) {
        "quark" -> quarkAccountRepository.getFreshCookie()
        "uc" -> ucAccountRepository.getFreshCookie()
        "baidu" -> baiduAccountRepository.getAccount()?.cookie
        "pan123" -> pan123AccountRepository.getAccount()?.accessToken
        "xunlei" -> xunleiAccountRepository.getAccount()?.accessToken?.takeIf { it.isNotBlank() }
        "c139" -> {
            val account = c139AccountRepository.getAccount() ?: return null
            account.cookie.takeIf { it.isNotBlank() } ?: account.authorization.takeIf { it.isNotBlank() }
        }
        "pan115" -> pan115AccountRepository.getAccount()?.cookie
        "guangya" -> guangyaAccountRepository.ensureAccessToken()
        "ilanzou" -> ilanzouAccountRepository.ensureAppToken()
        else -> null
    }

    private fun requirePlatformMatch(provider: String, shareUrl: String) {
        val parsed = ShareLinkParser.parse(shareUrl)
            ?: throw RpcException(
                RpcCodes.PARSE_FAILED,
                "无法识别分享链接",
                "provider=$provider url=${LogRedactor.url(shareUrl)}"
            )
        if (parsed.platform != platformOf(provider)) {
            throw RpcException(
                RpcCodes.PARSE_FAILED,
                "分享链接与网盘不匹配",
                "provider=$provider url=${LogRedactor.url(shareUrl)}"
            )
        }
    }

    private fun platformOf(provider: String): SharePlatform? = when (provider) {
        "quark" -> SharePlatform.QUARK
        "uc" -> SharePlatform.UC
        "baidu" -> SharePlatform.BAIDU
        "pan123" -> SharePlatform.PAN123
        "xunlei" -> SharePlatform.XUNLEI
        "c139" -> SharePlatform.C139
        "pan115" -> SharePlatform.PAN115
        "guangya" -> SharePlatform.GUANGYA
        "ilanzou" -> SharePlatform.ILANZOU
        else -> null
    }

    private fun resolveRepository(provider: String): ShareResolveRepository = when (provider) {
        "quark" -> quarkResolveRepository
        "uc" -> ucResolveRepository
        "baidu" -> baiduResolveRepository
        "pan123" -> pan123ResolveRepository
        "xunlei" -> xunleiResolveRepository
        "c139" -> c139ResolveRepository
        "pan115" -> pan115ResolveRepository
        "guangya" -> guangyaResolveRepository
        "ilanzou" -> ilanzouResolveRepository
        else -> throw RpcException(RpcCodes.UNSUPPORTED, "暂不支持这个网盘", "provider=$provider")
    }

    private fun defaultRootFid(provider: String): String = when (provider) {
        "quark" -> QuarkConstants.DEFAULT_PDIR_FID
        "uc" -> UCConstants.DEFAULT_PDIR_FID
        "pan123" -> "0"
        "baidu" -> ""
        "xunlei" -> "0"
        "c139" -> "0"
        "pan115" -> Pan115Constants.ROOT_CID
        "guangya" -> ""
        "ilanzou" -> ""
        else -> ""
    }

    private fun platformName(provider: String): String = when (provider) {
        "quark" -> "夸克网盘"
        "uc" -> "UC 网盘"
        "baidu" -> "百度网盘"
        "pan123" -> "123 云盘"
        "xunlei" -> "迅雷网盘"
        "c139" -> "139 云盘"
        "pan115" -> "115 网盘"
        "guangya" -> "光鸭云盘"
        "ilanzou" -> "蓝奏云优享版"
        else -> "网盘"
    }

    private fun shareKey(provider: String, shareUrl: String): String = "$provider|$shareUrl"

    private companion object {
        const val CONNECT_TIMEOUT_MS = 300_000L
        const val STATUS_VALIDATE_TIMEOUT_MS = 6_000L
        const val MAX_CACHED_SHARES = 16
        const val MAX_RESOLVE_DEPTH = 5
        const val MAX_RESOLVE_FOLDERS = 40
        const val MAX_RESOLVE_FILES = 2_000
    }
}

/**
 * 下载直链必须携带的请求头（与上游 ResolveViewModel.enqueueDownload 保持一致）：
 * 夸克/UC 缺 Cookie 与 Referer 会 412/403 或限速，百度需要网盘 UA，123 需要 Referer。
 */
internal fun buildDownloadHeaders(
    provider: String,
    credential: String,
    link: DownloadLink
): Map<String, String> {
    val guest = link.guestCookie
    return when (provider) {
        "baidu" -> linkedMapOf(
            "Cookie" to credential,
            "User-Agent" to BaiduConstants.UA_NETDISK
        )

        "pan123" -> linkedMapOf(
            "User-Agent" to Pan123Constants.WEB_UA,
            "Referer" to Pan123Constants.DOWNLOAD_REFERER
        )

        "uc" -> if (guest.isNotBlank()) {
            linkedMapOf(
                "Cookie" to guest,
                "User-Agent" to UCConstants.GUEST_UA,
                "Sec-Ch-Ua" to UCConstants.GUEST_SEC_CH_UA,
                "Referer" to UCConstants.DOWNLOAD_REFERER,
                "Origin" to UCConstants.WEB_ORIGIN
            )
        } else {
            linkedMapOf(
                "Cookie" to credential,
                "User-Agent" to UCConstants.USER_AGENT,
                "Referer" to UCConstants.DOWNLOAD_REFERER,
                "Origin" to UCConstants.WEB_ORIGIN
            )
        }

        "quark" -> if (guest.isNotBlank()) {
            linkedMapOf(
                "Cookie" to guest,
                "User-Agent" to QuarkConstants.API_USER_AGENT,
                "Referer" to QuarkConstants.DOWNLOAD_REFERER
            )
        } else {
            linkedMapOf(
                "Cookie" to credential,
                "User-Agent" to QuarkConstants.API_USER_AGENT,
                "Referer" to QuarkConstants.DOWNLOAD_REFERER
            )
        }

        "xunlei" -> linkedMapOf(
            "User-Agent" to XunleiConstants.APP_UA
        )

        "c139" -> linkedMapOf(
            "User-Agent" to C139Constants.PC_UA
        )

        "pan115" -> linkedMapOf(
            "Cookie" to Pan115Constants.mergeCookies(credential, guest),
            "User-Agent" to Pan115Constants.CLIENT_UA,
            "Referer" to Pan115Constants.DOWNLOAD_REFERER
        )

        "guangya" -> linkedMapOf(
            "User-Agent" to GuangYaConstants.WEB_UA,
            "Referer" to GuangYaConstants.DOWNLOAD_REFERER
        )

        "ilanzou" -> linkedMapOf(
            "User-Agent" to ILanzouConstants.WEB_UA,
            "Referer" to ILanzouConstants.DOWNLOAD_REFERER,
            "Origin" to ILanzouConstants.DOWNLOAD_ORIGIN
        )

        else -> emptyMap()
    }
}
