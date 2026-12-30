package xyz.marclopez.stream.files

import com.hierynomus.msdtyp.AccessMask
import com.hierynomus.mserref.NtStatus
import com.hierynomus.msfscc.FileAttributes
import com.hierynomus.mssmb2.*
import com.hierynomus.security.jce.JceSecurityProvider
import com.hierynomus.smbj.SMBClient
import com.hierynomus.smbj.SmbConfig
import com.hierynomus.smbj.auth.AuthenticationContext
import com.hierynomus.smbj.common.SMBRuntimeException
import com.hierynomus.smbj.session.Session
import com.hierynomus.smbj.share.DiskShare
import com.hierynomus.smbj.share.PipeShare
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runInterruptible
import xyz.marclopez.stream.share.Link
import xyz.marclopez.stream.source.Problem
import xyz.marclopez.stream.source.SourceException
import java.io.IOException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.util.EnumSet
import java.util.concurrent.TimeUnit

/** An address as somebody may type it: "nas", "192.168.1.20", "smb://nas/films/new" or "\\nas\films". */
data class Typed(val host: String, val share: String, val path: String) {
    companion object {
        fun parse(s: String): Typed? {
            val parts = s.trim().replace('\\', '/').let { if (it.startsWith("smb://", true)) it.substring(6) else it }.split('/').filter { it.isNotBlank() }
            val host = parts.firstOrNull()?.substringAfterLast('@') ?: return null
            if (host.any { it.isWhitespace() } || "://" in s && !s.trim().startsWith("smb://", true) || parts.any { it == ".." }) return null
            return Typed(host, parts.getOrElse(1) { "" }, parts.drop(2).joinToString("/"))
        }
    }
}

/** A shared folder on another computer. It is only ever read. */
class SmbStore(private val place: Place) : Store {
    private var client: SMBClient? = null
    private var session: Session? = null
    private var disk: DiskShare? = null
    /** Whether others on the network could read along. Known once connected. */
    @Volatile var encrypted = false; private set

    @Synchronized private fun session(): Session {
        session?.let { return it }
        val host = place.host.substringBeforeLast(':').takeIf { place.host.count { c -> c == ':' } == 1 } ?: place.host
        val port = place.host.substringAfterLast(':', "").toIntOrNull()?.takeIf { host != place.host && it in 1..65535 } ?: 445
        val address = InetAddress.getByName(host)
        // A login for a computer at home is never sent over the internet.
        if (!Link.near(address)) throw SourceException(Problem.UNREACHABLE)
        val config = SmbConfig.builder()
            // Guests have no key to sign with, which version 3 insists on.
            .withDialects(*(if (place.guest) arrayOf(SMB2Dialect.SMB_2_1, SMB2Dialect.SMB_2_0_2) else arrayOf(SMB2Dialect.SMB_3_1_1, SMB2Dialect.SMB_3_0_2, SMB2Dialect.SMB_3_0, SMB2Dialect.SMB_2_1, SMB2Dialect.SMB_2_0_2)))
            .withSecurityProvider(JceSecurityProvider())
            .withSigningRequired(!place.guest).withSigningEnabled(!place.guest).withEncryptData(!place.guest)
            .withReadBufferSize(1 shl 20).withTimeout(8, TimeUnit.SECONDS).withSoTimeout(30, TimeUnit.SECONDS).withDfsEnabled(false).build()
        val c = SMBClient(config).also { client = it }
        val connection = try { c.connect(host, port) } catch (e: Exception) {
            if (e is SourceException) throw e
            // Something answers there but not in a version that is safe to use.
            throw SourceException(if (answers(address, port)) Problem.UNSUPPORTED else Problem.UNREACHABLE)
        }
        val login = if (place.guest) AuthenticationContext("Guest", CharArray(0), "") else AuthenticationContext(place.user, place.pass.toCharArray(), place.domain)
        val s = try { connection.authenticate(login) } catch (e: SMBRuntimeException) {
            // The library itself refuses to go on as a guest where a login was given, and says so without a code.
            val chain = generateSequence<Throwable>(e) { it.cause }
            throw if (chain.none { it is SMBApiException || it is IOException || it is java.util.concurrent.TimeoutException }) SourceException(Problem.REJECTED) else e
        }
        // A server that lets a wrong login in as a guest would not show what was asked for.
        if (!place.guest && (s.isGuest || s.isAnonymous)) throw SourceException(Problem.REJECTED)
        encrypted = s.shouldEncryptData()
        return s.also { session = it }
    }
    private fun answers(a: InetAddress, port: Int) = try { Socket().use { it.connect(InetSocketAddress(a, port), 3000) }; true } catch (_: IOException) { false }

    @Synchronized private fun disk(): DiskShare = disk ?: ((session().connectShare(place.share) as? DiskShare) ?: throw SourceException(Problem.UNAVAILABLE)).also { disk = it }

    private suspend fun <T> asking(block: () -> T): T = runInterruptible(Dispatchers.IO) { try { block() } catch (e: Exception) { throw problem(e) } }

    /** Only what kind of trouble it is: the library's own words can name the server and the user. */
    private fun problem(e: Exception): Exception {
        if (e is SourceException || e is InterruptedException) return e
        val status = generateSequence<Throwable>(e) { it.cause }.filterIsInstance<SMBApiException>().firstOrNull()?.status
        return SourceException(when (status) {
            NtStatus.STATUS_LOGON_FAILURE, NtStatus.STATUS_ACCESS_DENIED, NtStatus.STATUS_PASSWORD_EXPIRED, NtStatus.STATUS_ACCOUNT_DISABLED, NtStatus.STATUS_LOGON_TYPE_NOT_GRANTED -> Problem.REJECTED
            NtStatus.STATUS_OBJECT_NAME_NOT_FOUND, NtStatus.STATUS_OBJECT_PATH_NOT_FOUND, NtStatus.STATUS_NO_SUCH_FILE, NtStatus.STATUS_NOT_FOUND, NtStatus.STATUS_BAD_NETWORK_NAME, NtStatus.STATUS_STOPPED_ON_SYMLINK -> Problem.UNAVAILABLE
            else -> Problem.UNREACHABLE
        })
    }

    private fun full(path: String) = (place.path.split('/') + safe(path)).filter { it.isNotEmpty() }.joinToString("\\")

    override suspend fun list(path: String): List<Entry> = asking {
        disk().list(full(path)).mapNotNull { f ->
            val attributes = f.fileAttributes
            val folder = attributes and FileAttributes.FILE_ATTRIBUTE_DIRECTORY.value != 0L
            val hidden = attributes and (FileAttributes.FILE_ATTRIBUTE_HIDDEN.value or FileAttributes.FILE_ATTRIBUTE_SYSTEM.value) != 0L
            // A folder that points somewhere else could lead round in circles.
            val points = folder && attributes and FileAttributes.FILE_ATTRIBUTE_REPARSE_POINT.value != 0L
            if (hidden || points || !plainName(f.fileName)) null else Entry(f.fileName, folder, f.endOfFile, f.lastWriteTime.toEpochMillis())
        }
    }

    override suspend fun open(path: String): Reader = asking {
        val f = disk().openFile(full(path), EnumSet.of(AccessMask.GENERIC_READ), null, SMB2ShareAccess.ALL, SMB2CreateDisposition.FILE_OPEN, null)
        val length = f.fileInformation.standardInformation.endOfFile
        object : Reader {
            override val size = length
            override fun read(at: Long, into: ByteArray, off: Int, len: Int): Int = try { f.read(into, at, off, len) } catch (e: SMBRuntimeException) { throw IOException(problem(e)) }
            override fun close() { runCatching { f.close() } }
        }
    }

    /** Folders that are shared there, without those a computer keeps for its administrator. */
    suspend fun shares(): List<String> = asking {
        (session().connectShare("IPC$") as PipeShare).use { pipes ->
            pipes.open("srvsvc", SMB2ImpersonationLevel.Impersonation, EnumSet.of(AccessMask.GENERIC_READ, AccessMask.GENERIC_WRITE), null, SMB2ShareAccess.ALL, SMB2CreateDisposition.FILE_OPEN, null).use { pipe ->
                ShareList.ask { pipe.write(it); { b -> pipe.read(b) } }
            }
        }.filterNot { it.endsWith("$") }.sortedBy { it.lowercase() }
    }

    override fun close() { val c = synchronized(this) { client.also { client = null; session = null; disk = null } }; runCatching { c?.close() } }
}

/** Nothing outside the place itself, whoever made the path. */
fun safe(path: String): List<String> = path.split('/').filter { it.isNotEmpty() }.onEach { if (!plainName(it)) throw SourceException(Problem.UNAVAILABLE) }
fun plainName(n: String) = n.isNotEmpty() && n != "." && n != ".." && n.none { it == '/' || it == '\\' || it == '\u0000' }
