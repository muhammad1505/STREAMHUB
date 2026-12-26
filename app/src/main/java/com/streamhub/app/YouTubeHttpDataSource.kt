package com.streamhub.app

import android.net.Uri
import androidx.media3.common.C
import androidx.media3.common.PlaybackException
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.BaseDataSource
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSourceException
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.HttpDataSource
import androidx.media3.datasource.HttpUtil
import org.schabi.newpipe.extractor.NewPipe
import org.schabi.newpipe.extractor.services.youtube.YoutubeParsingHelper
import java.io.EOFException
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.zip.GZIPInputStream
import kotlin.math.min

@UnstableApi
internal class YouTubeHttpDataSourceFactory(
    private val rangeParameterEnabled: Boolean,
    private val rnParameterEnabled: Boolean,
) : DataSource.Factory {
    override fun createDataSource(): DataSource =
        YouTubeHttpDataSource(rangeParameterEnabled, rnParameterEnabled)
}

// Plays YouTube stream URLs the way NewPipe does: POST with a tiny body,
// Origin/Referer headers for web URLs, and optional rn/range query parameters
// instead of the Range header.
@UnstableApi
internal class YouTubeHttpDataSource(
    private val rangeParameterEnabled: Boolean,
    private val rnParameterEnabled: Boolean,
) : BaseDataSource(/* isNetwork = */ true), HttpDataSource {
    private var connection: HttpURLConnection? = null
    private var inputStream: InputStream? = null
    private var dataSpec: DataSpec? = null
    private var responseHeaders: Map<String, List<String>> = emptyMap()
    private var responseCode = 0
    private var bytesRead = 0L
    private var bytesToRead = 0L
    private var opened = false
    private var requestNumber = 1
    private val requestProperties = HashMap<String, String>()

    override fun getUri(): Uri? = dataSpec?.uri

    override fun getResponseCode(): Int = responseCode

    override fun getResponseHeaders(): Map<String, List<String>> = responseHeaders

    override fun setRequestProperty(name: String, value: String) {
        requestProperties[name] = value
    }

    override fun clearRequestProperty(name: String) {
        requestProperties.remove(name)
    }

    override fun clearAllRequestProperties() {
        requestProperties.clear()
    }

    override fun open(dataSpec: DataSpec): Long {
        this.dataSpec = dataSpec
        bytesRead = 0
        bytesToRead = 0
        transferInitializing(dataSpec)

        val httpConnection: HttpURLConnection
        val code: Int
        val message: String
        try {
            httpConnection = makeConnection(dataSpec)
            connection = httpConnection
            code = httpConnection.responseCode
            responseCode = code
            message = httpConnection.responseMessage.orEmpty()
        } catch (error: IOException) {
            closeConnectionQuietly()
            throw HttpDataSource.HttpDataSourceException.createForIOException(
                error,
                dataSpec,
                HttpDataSource.HttpDataSourceException.TYPE_OPEN,
            )
        }

        val headers = HashMap<String, List<String>>()
        httpConnection.headerFields?.forEach { (key, value) ->
            if (key != null && value != null) headers[key] = value
        }
        responseHeaders = headers

        if (code < 200 || code > 299) {
            if (code == 416) {
                val documentSize = HttpUtil.getDocumentSize(
                    httpConnection.getHeaderField("Content-Range"),
                )
                if (dataSpec.position == documentSize) {
                    opened = true
                    transferStarted(dataSpec)
                    return if (dataSpec.length != C.LENGTH_UNSET.toLong()) dataSpec.length else 0L
                }
            }
            var errorBody = ByteArray(0)
            try {
                errorBody = httpConnection.errorStream?.readBytes() ?: ByteArray(0)
            } catch (_: IOException) {
            }
            closeConnectionQuietly()
            val cause = if (code == 416) {
                DataSourceException(PlaybackException.ERROR_CODE_IO_READ_POSITION_OUT_OF_RANGE)
            } else {
                null
            }
            throw HttpDataSource.InvalidResponseCodeException(
                code,
                message,
                cause,
                headers,
                dataSpec,
                errorBody,
            )
        }

        val bytesToSkip = if (!rangeParameterEnabled && code == 200 && dataSpec.position != 0L) {
            dataSpec.position
        } else {
            0L
        }
        val compressed = isCompressed(httpConnection)
        bytesToRead = if (!compressed) {
            if (dataSpec.length != C.LENGTH_UNSET.toLong()) {
                dataSpec.length
            } else {
                val contentLength = HttpUtil.getContentLength(
                    httpConnection.getHeaderField("Content-Length"),
                    httpConnection.getHeaderField("Content-Range"),
                )
                if (contentLength != C.LENGTH_UNSET.toLong()) {
                    contentLength - bytesToSkip
                } else {
                    C.LENGTH_UNSET.toLong()
                }
            }
        } else {
            dataSpec.length
        }

        try {
            var stream: InputStream = httpConnection.inputStream
            if (compressed) stream = GZIPInputStream(stream)
            inputStream = stream
        } catch (error: IOException) {
            closeConnectionQuietly()
            throw HttpDataSource.HttpDataSourceException(
                error,
                dataSpec,
                PlaybackException.ERROR_CODE_IO_UNSPECIFIED,
                HttpDataSource.HttpDataSourceException.TYPE_OPEN,
            )
        }

        opened = true
        transferStarted(dataSpec)
        try {
            skipFully(bytesToSkip)
        } catch (error: IOException) {
            closeConnectionQuietly()
            if (error is HttpDataSource.HttpDataSourceException) throw error
            throw HttpDataSource.HttpDataSourceException(
                error,
                dataSpec,
                PlaybackException.ERROR_CODE_IO_UNSPECIFIED,
                HttpDataSource.HttpDataSourceException.TYPE_OPEN,
            )
        }
        return bytesToRead
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if (length == 0) return 0
        val source = inputStream ?: return C.RESULT_END_OF_INPUT
        val spec = dataSpec ?: DataSpec(Uri.EMPTY)
        try {
            val toRead = if (bytesToRead != C.LENGTH_UNSET.toLong()) {
                val remaining = bytesToRead - bytesRead
                if (remaining == 0L) return C.RESULT_END_OF_INPUT
                min(length.toLong(), remaining).toInt()
            } else {
                length
            }
            val read = source.read(buffer, offset, toRead)
            if (read == -1) return C.RESULT_END_OF_INPUT
            bytesRead += read
            bytesTransferred(read)
            return read
        } catch (error: IOException) {
            throw HttpDataSource.HttpDataSourceException.createForIOException(
                error,
                spec,
                HttpDataSource.HttpDataSourceException.TYPE_READ,
            )
        }
    }

    override fun close() {
        try {
            inputStream?.close()
        } catch (error: IOException) {
            throw HttpDataSource.HttpDataSourceException(
                error,
                dataSpec ?: DataSpec(Uri.EMPTY),
                HttpDataSource.HttpDataSourceException.TYPE_CLOSE,
            )
        } finally {
            inputStream = null
            closeConnectionQuietly()
            if (opened) {
                opened = false
                transferEnded()
            }
        }
    }

    private fun makeConnection(spec: DataSpec): HttpURLConnection {
        val originalUrl = spec.uri.toString()
        val isVideoPlaybackUrl = spec.uri.path?.startsWith("/videoplayback") == true
        var requestUrl = originalUrl
        if (isVideoPlaybackUrl) {
            if (rnParameterEnabled && !requestUrl.contains("&rn=")) {
                requestUrl += "&rn=$requestNumber"
                requestNumber++
            }
            if (rangeParameterEnabled) {
                buildRangeParameter(spec.position, spec.length)?.let { requestUrl += it }
            }
        }

        val httpConnection = URL(requestUrl).openConnection() as HttpURLConnection
        httpConnection.connectTimeout = CONNECT_TIMEOUT_MS
        httpConnection.readTimeout = READ_TIMEOUT_MS
        httpConnection.instanceFollowRedirects = true

        val headers = HashMap<String, String>()
        headers.putAll(requestProperties)
        headers.putAll(spec.httpRequestHeaders)
        headers.forEach { (name, value) ->
            try {
                httpConnection.setRequestProperty(name, value)
            } catch (_: IllegalArgumentException) {
            }
        }

        if (!rangeParameterEnabled) {
            HttpUtil.buildRangeRequestHeader(spec.position, spec.length)?.let { range ->
                httpConnection.setRequestProperty("Range", range)
            }
        }
        if (YoutubeParsingHelper.isWebStreamingUrl(requestUrl)) {
            httpConnection.setRequestProperty("Origin", YOUTUBE_BASE_URL)
            httpConnection.setRequestProperty("Referer", YOUTUBE_BASE_URL)
            httpConnection.setRequestProperty("Sec-Fetch-Dest", "empty")
            httpConnection.setRequestProperty("Sec-Fetch-Mode", "cors")
            httpConnection.setRequestProperty("Sec-Fetch-Site", "cross-site")
        }
        httpConnection.setRequestProperty("TE", "trailers")
        if (YoutubeParsingHelper.isVisionOsStreamingUrl(requestUrl)) {
            httpConnection.setRequestProperty(
                "User-Agent",
                YoutubeParsingHelper.getVisionOsUserAgent(NewPipe.getPreferredLocalization()),
            )
        } else {
            httpConnection.setRequestProperty("User-Agent", USER_AGENT)
        }
        val allowGzip = spec.isFlagSet(DataSpec.FLAG_ALLOW_GZIP)
        httpConnection.setRequestProperty("Accept-Encoding", if (allowGzip) "gzip" else "identity")
        httpConnection.requestMethod = "POST"
        httpConnection.doOutput = true
        httpConnection.setFixedLengthStreamingMode(POST_BODY.size)
        httpConnection.connect()
        httpConnection.outputStream.use { it.write(POST_BODY) }
        return httpConnection
    }

    private fun skipFully(bytesToSkip: Long) {
        if (bytesToSkip <= 0) return
        val source = inputStream ?: throw EOFException("Stream belum dibuka")
        val scratch = ByteArray(4096)
        var remaining = bytesToSkip
        while (remaining > 0) {
            val read = source.read(scratch, 0, min(scratch.size.toLong(), remaining).toInt())
            if (read == -1) throw EOFException("Stream berakhir sebelum posisi yang diminta")
            remaining -= read
        }
    }

    private fun isCompressed(httpConnection: HttpURLConnection): Boolean {
        val encoding = httpConnection.contentEncoding.orEmpty()
        return encoding.contains("gzip", ignoreCase = true)
    }

    private fun closeConnectionQuietly() {
        connection?.let { runCatching { it.disconnect() } }
        connection = null
    }

    private fun buildRangeParameter(position: Long, length: Long): String? {
        if (position == 0L && length == C.LENGTH_UNSET.toLong()) return null
        val range = StringBuilder("&range=")
        range.append(position)
        range.append('-')
        if (length != C.LENGTH_UNSET.toLong()) {
            range.append(position + length - 1)
        }
        return range.toString()
    }

    private companion object {
        const val CONNECT_TIMEOUT_MS = 15_000
        const val READ_TIMEOUT_MS = 30_000
        const val YOUTUBE_BASE_URL = "https://www.youtube.com"
        const val USER_AGENT =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64; rv:153.0) Gecko/20100101 Firefox/153.0"
        val POST_BODY = byteArrayOf(0x78, 0)
    }
}
