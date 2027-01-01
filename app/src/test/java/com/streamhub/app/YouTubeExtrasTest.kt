package com.streamhub.app

import androidx.media3.common.MimeTypes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.schabi.newpipe.extractor.exceptions.ContentNotAvailableException

class YouTubeExtrasTest {
    private fun track(
        id: String,
        itag: Int,
        mimeType: String,
        height: Int,
        videoOnly: Boolean = false,
    ) = TrackOption(
        url = "https://example.test/$id",
        itag = itag,
        mimeType = mimeType,
        codec = null,
        bitrate = 500_000,
        height = height,
        videoOnly = videoOnly,
    )

    @Test
    fun qualityHeightsCombinesMuxedAndVideoOnlyWhenAudioExists() {
        val heights = qualityHeights(
            muxedTracks = listOf(track("360", 18, "video/mp4", height = 360)),
            videoOnlyTracks = listOf(
                track("1080", 137, "video/mp4", height = 1080, videoOnly = true),
                track("480", 135, "video/mp4", height = 480, videoOnly = true),
            ),
            hasAudio = true,
        )

        assertEquals(listOf(1080, 480, 360), heights)
    }

    @Test
    fun qualityHeightsSkipsVideoOnlyWithoutAudio() {
        val heights = qualityHeights(
            muxedTracks = listOf(track("360", 18, "video/mp4", height = 360)),
            videoOnlyTracks = listOf(
                track("1080", 137, "video/mp4", height = 1080, videoOnly = true),
            ),
            hasAudio = false,
        )

        assertEquals(listOf(360), heights)
    }

    @Test
    fun qualityHeightsIgnoresAbove1080pAndInvalidTracks() {
        val heights = qualityHeights(
            muxedTracks = listOf(
                track("blank", 19, "video/mp4", height = 720).copy(url = ""),
                track("720", 22, "video/mp4", height = 720),
            ),
            videoOnlyTracks = listOf(
                track("1440", 271, "video/webm", height = 1440, videoOnly = true),
            ),
            hasAudio = true,
        )

        assertEquals(listOf(720), heights)
    }

    @Test
    fun parseTargetRecognizesVideoLinks() {
        val expected = YouTubeDownloadTarget.Video("dQw4w9WgXcQ")
        assertEquals(
            expected,
            parseYouTubeDownloadTarget("https://www.youtube.com/watch?v=dQw4w9WgXcQ"),
        )
        assertEquals(
            expected,
            parseYouTubeDownloadTarget("https://youtu.be/dQw4w9WgXcQ?si=abc"),
        )
        assertEquals(
            expected,
            parseYouTubeDownloadTarget("youtu.be/dQw4w9WgXcQ"),
        )
        assertEquals(
            expected,
            parseYouTubeDownloadTarget("https://www.youtube.com/shorts/dQw4w9WgXcQ"),
        )
        assertEquals(
            expected,
            parseYouTubeDownloadTarget(
                "https://www.youtube.com/watch?v=dQw4w9WgXcQ&list=PL123",
            ),
        )
    }

    @Test
    fun parseTargetRecognizesPlaylistLinks() {
        assertEquals(
            YouTubeDownloadTarget.Playlist("https://www.youtube.com/playlist?list=PL123"),
            parseYouTubeDownloadTarget("https://www.youtube.com/playlist?list=PL123"),
        )
    }

    @Test
    fun parseTargetRejectsOtherHostsAndInvalidIds() {
        assertNull(parseYouTubeDownloadTarget("https://example.com/watch?v=dQw4w9WgXcQ"))
        assertNull(parseYouTubeDownloadTarget("https://www.youtube.com/watch?v=pendek"))
        assertNull(parseYouTubeDownloadTarget(""))
        assertNull(parseYouTubeDownloadTarget("https://www.youtube.com/playlist"))
    }

    @Test
    fun formatCountUsesIndonesianShortSuffix() {
        assertEquals("999", formatCount(999))
        assertEquals("1,2 rb", formatCount(1_200))
        assertEquals("2 jt", formatCount(2_000_000))
        assertEquals("-", formatCount(-1))
    }

    @Test
    fun sanitizeFileNameRemovesUnsafeCharacters() {
        val cleaned = sanitizeFileName("Belajar/Kotlin: Cepat? \"Seru\" ")
        assertFalse(cleaned.contains('/'))
        assertFalse(cleaned.contains(':'))
        assertFalse(cleaned.contains('?'))
        assertFalse(cleaned.contains('"'))
        assertTrue(cleaned.startsWith("Belajar Kotlin"))
    }

    @Test
    fun formatDurationUsesClockFormat() {
        assertEquals("0:00", formatDuration(0))
        assertEquals("1:05", formatDuration(65))
        assertEquals("1:02:05", formatDuration(3725))
        assertEquals("", formatDuration(-1))
    }

    @Test
    fun localizeUploadDateTranslatesEnglishRelativeTime() {
        assertEquals("5 hari lalu", localizeUploadDate("5 days ago"))
        assertEquals("Disiarkan 21 jam lalu", localizeUploadDate("Streamed 21 hours ago"))
        assertEquals("2 hari yang lalu", localizeUploadDate("2 hari yang lalu"))
        assertEquals("", localizeUploadDate("  "))
    }

    @Test
    fun commentInitialSkipsAtSymbol() {
        assertEquals("J", commentInitial("@JetpackGamer456"))
        assertEquals("A", commentInitial("  @andi  "))
        assertEquals("?", commentInitial("@"))
        assertEquals("?", commentInitial(""))
    }

    @Test
    fun cleanYouTubeDescriptionRemovesHtmlAndNormalizesLines() {
        val raw = "Halo<br>Dunia <a href=\"https://contoh.test\">tautan</a> &amp; lagi<br><br><br>Selesai"
        val cleaned = cleanYouTubeDescription(raw)
        assertEquals("Halo\nDunia tautan & lagi\n\nSelesai", cleaned)
    }

    @Test
    fun playbackSpeedAndQualityLabelsAreReadable() {
        assertEquals("1x", formatPlaybackSpeed(1f))
        assertEquals("1,25x", formatPlaybackSpeed(1.25f))
        assertEquals("0,5x", formatPlaybackSpeed(0.5f))
        assertEquals("Otomatis (720p)", qualitySummaryLabel(null, listOf(720, 360)))
        assertEquals("Otomatis", qualitySummaryLabel(null, emptyList()))
        assertEquals("480p", qualitySummaryLabel(480, listOf(720, 360)))
    }

    @Test
    fun subtitleMimeTypeUsesMedia3Constants() {
        assertEquals(MimeTypes.APPLICATION_TTML, subtitleMimeType("ttml"))
        assertEquals(MimeTypes.TEXT_VTT, subtitleMimeType("VTT"))
        assertEquals(MimeTypes.APPLICATION_SUBRIP, subtitleMimeType("srt"))
        assertNull(subtitleMimeType("unknown"))
    }

    @Test
    fun subtitleFetchUrlForcesWebVttAndDropsTranslation() {
        assertEquals(
            "https://www.youtube.com/api/timedtext?v=abc&lang=id&fmt=vtt",
            subtitleFetchUrl("https://www.youtube.com/api/timedtext?v=abc&lang=id&fmt=ttml&tlang=en"),
        )
        assertEquals(
            "https://www.youtube.com/api/timedtext?lang=id&fmt=vtt",
            subtitleFetchUrl("https://www.youtube.com/api/timedtext?lang=id"),
        )
        assertEquals("", subtitleFetchUrl("  "))
    }

    @Test
    fun parseSubtitleCuesReadsWebVttAndFindsActiveCue() {
        val vtt = """
            WEBVTT

            NOTE komentar

            00:00:01.000 --> 00:00:03.500 align:start position:0%
            Halo <c>dunia</c>
            baris dua

            1
            00:00:04.000 --> 00:00:05.000
            Selesai &amp; jelas
        """.trimIndent()

        val cues = parseSubtitleCues(vtt)
        assertEquals(2, cues.size)
        assertEquals(1000L, cues[0].startMs)
        assertEquals(3500L, cues[0].endMs)
        assertEquals("Halo dunia\nbaris dua", cues[0].text)
        assertEquals("Selesai & jelas", cues[1].text)
        assertEquals("Halo dunia\nbaris dua", activeSubtitleCue(cues, 2000L))
        assertNull(activeSubtitleCue(cues, 3800L))
        assertEquals("Selesai & jelas", activeSubtitleCue(cues, 4500L))
    }

    @Test
    fun parseSubtitleCuesReadsSrtAndTtmlFallback() {
        val srt = "1\n00:00:01,500 --> 00:00:02,000\nHai\n"
        val srtCues = parseSubtitleCues(srt)
        assertEquals(1, srtCues.size)
        assertEquals(1500L, srtCues[0].startMs)
        assertEquals("Hai", srtCues[0].text)

        val ttml = "<tt><body><div><p begin=\"00:00:01.000\" end=\"00:00:02.000\">Tes</p></div></body></tt>"
        val ttmlCues = parseSubtitleCues(ttml)
        assertEquals(1, ttmlCues.size)
        assertEquals("Tes", ttmlCues[0].text)
    }

    @Test
    fun ytDlpFormatSelectorMapsDownloadChoices() {
        assertEquals(
            "best[height<=1080][ext=mp4]/best[height<=1080]/best[ext=mp4]/best",
            ytDlpFormatSelector(YouTubeDownloadChoice.VideoWithAudio(1080)),
        )
        assertEquals(
            "best[ext=mp4]/best",
            ytDlpFormatSelector(YouTubeDownloadChoice.VideoWithAudio(null)),
        )
        assertEquals(
            "bestvideo[height<=720][ext=mp4]/bestvideo[height<=720]/bestvideo",
            ytDlpFormatSelector(YouTubeDownloadChoice.VideoOnly(720)),
        )
        assertEquals(
            "bestaudio[format_id=251]/bestaudio[ext=m4a]/bestaudio",
            ytDlpFormatSelector(YouTubeDownloadChoice.AudioOnly(251)),
        )
        assertEquals(
            "bestaudio[ext=m4a]/bestaudio",
            ytDlpFormatSelector(YouTubeDownloadChoice.AudioOnly(null)),
        )
    }

    @Test
    fun interleaveVideosRoundRobinsAndDeduplicates() {
        fun video(id: String) = YoutubeVideo(
            id = id,
            title = id,
            channel = "channel",
            views = "1 x ditonton",
            published = "1 hari lalu",
            duration = "1:00",
            durationSeconds = 60,
        )
        val result = interleaveVideos(
            listOf(
                listOf(video("a1"), video("a2"), video("shared")),
                listOf(video("b1"), video("shared"), video("b2")),
            ),
            5,
        )
        assertEquals(listOf("a1", "b1", "a2", "shared", "b2"), result.map { it.id })
    }

    @Test
    fun parseIosProducerResponseBuildsAdaptiveStreams() {
        val json = """
            {
              "playabilityStatus": {"status": "OK"},
              "videoDetails": {
                "title": "Lagu Anak",
                "author": "Channel Anak",
                "lengthSeconds": "125",
                "viewCount": "12345",
                "shortDescription": "Deskripsi<br>anak"
              },
              "streamingData": {
                "adaptiveFormats": [
                  {
                    "itag": 299,
                    "url": "https://example.test/v1080",
                    "mimeType": "video/mp4; codecs=\"avc1.64002A\"",
                    "bitrate": 5000000,
                    "width": 1920,
                    "height": 1080,
                    "fps": 60,
                    "qualityLabel": "1080p60",
                    "quality": "hd1080",
                    "contentLength": "1000",
                    "approxDurationMs": "125000"
                  },
                  {
                    "itag": 140,
                    "url": "https://example.test/a140",
                    "mimeType": "audio/mp4; codecs=\"mp4a.40.2\"",
                    "bitrate": 128000,
                    "audioSampleRate": "44100",
                    "audioChannels": 2,
                    "quality": "medium",
                    "contentLength": "200",
                    "approxDurationMs": "125000"
                  }
                ]
              }
            }
        """.trimIndent()

        val resolved = parseIosProducerPlayerResponse(json)

        assertEquals("Lagu Anak", resolved.title)
        assertEquals("Channel Anak", resolved.uploader)
        assertEquals("Deskripsi\nanak", resolved.description)
        assertEquals(125L, resolved.durationSeconds)
        assertEquals(12345L, resolved.viewCount)
        assertTrue(resolved.progressiveOnly)
        assertEquals(listOf(1080), availableQualityHeights(resolved))
        val selected = selectYouTubeStreams(resolved, 1080)
        assertEquals(1080, selected.videoOnly?.height)
        assertEquals(140, selected.audio?.itag)
    }

    @Test(expected = ContentNotAvailableException::class)
    fun parseIosProducerResponseRejectsUnplayableStatus() {
        parseIosProducerPlayerResponse(
            """{"playabilityStatus":{"status":"UNPLAYABLE","reason":"This video is not available"}}""",
        )
    }

    @Test
    fun downloadOptionsListVideoAudioAndAudioStreams() {
        val json = """
            {
              "playabilityStatus": {"status": "OK"},
              "videoDetails": {
                "title": "Lagu Uji",
                "author": "Channel Uji",
                "lengthSeconds": "60"
              },
              "streamingData": {
                "formats": [
                  {
                    "itag": 18,
                    "url": "https://example.test/muxed360",
                    "mimeType": "video/mp4; codecs=\"avc1.42001E, mp4a.40.2\"",
                    "bitrate": 600000,
                    "width": 640,
                    "height": 360,
                    "qualityLabel": "360p",
                    "contentLength": "500"
                  }
                ],
                "adaptiveFormats": [
                  {
                    "itag": 137,
                    "url": "https://example.test/video1080",
                    "mimeType": "video/mp4; codecs=\"avc1.640028\"",
                    "bitrate": 2500000,
                    "width": 1920,
                    "height": 1080,
                    "qualityLabel": "1080p",
                    "contentLength": "900"
                  },
                  {
                    "itag": 140,
                    "url": "https://example.test/audio128",
                    "mimeType": "audio/mp4; codecs=\"mp4a.40.2\"",
                    "bitrate": 128000,
                    "quality": "medium"
                  },
                  {
                    "itag": 251,
                    "url": "https://example.test/audio160",
                    "mimeType": "audio/webm; codecs=\"opus\"",
                    "bitrate": 160000,
                    "quality": "medium"
                  }
                ]
              }
            }
        """.trimIndent()

        val resolved = parseIosProducerPlayerResponse(json)
        val options = buildYouTubeDownloadOptions(resolved)

        assertEquals(
            listOf(
                YouTubeDownloadChoice.Merged(1080, YouTubeVideoFormat.H264, 137, 140),
                YouTubeDownloadChoice.VideoWithAudio(360, 18),
                YouTubeDownloadChoice.VideoOnly(1080, 137),
                YouTubeDownloadChoice.AudioOnly(251, "webm", 160),
                YouTubeDownloadChoice.AudioOnly(140, "m4a", 128),
            ),
            options.map { it.choice },
        )
        assertEquals("Video + audio • MP4 (H.264)", options.first().detail)
        assertTrue(options.any { it.label == "1080p" && it.detail.contains("tanpa suara") })
        assertTrue(options.any { it.label == "160 kbps" && it.detail == "Audio saja • WEBM (Opus)" })

        val muxed = resolveYouTubeDownloadStream(
            resolved,
            YouTubeDownloadChoice.VideoWithAudio(360),
        )
        assertEquals("https://example.test/muxed360", muxed.url)
        assertEquals("mp4", muxed.extension)
        assertEquals("video/mp4", muxed.mimeType)

        val videoOnly = resolveYouTubeDownloadStream(
            resolved,
            YouTubeDownloadChoice.VideoOnly(1080),
        )
        assertEquals("https://example.test/video1080", videoOnly.url)
        assertEquals("_1080p_tanpa_suara", videoOnly.fileNameSuffix)

        val audio = resolveYouTubeDownloadStream(
            resolved,
            YouTubeDownloadChoice.AudioOnly(251),
        )
        assertEquals("https://example.test/audio160", audio.url)
        assertEquals("webm", audio.extension)
        assertEquals("_audio_160kbps", audio.fileNameSuffix)
    }

    private fun videoJson(itag: Int, mime: String, codec: String, width: Int, height: Int, label: String) =
        """{"itag":$itag,"url":"https://example.test/$itag","mimeType":"$mime; codecs=\"$codec\"",
            "bitrate":1000000,"width":$width,"height":$height,"qualityLabel":"$label"}"""

    private fun audioJson(itag: Int, mime: String, codec: String, bitrate: Int) =
        """{"itag":$itag,"url":"https://example.test/$itag","mimeType":"$mime; codecs=\"$codec\"",
            "bitrate":$bitrate}"""

    private fun adaptive(vararg formats: String) = parseIosProducerPlayerResponse(
        """{"playabilityStatus":{"status":"OK"},
            "streamingData":{"adaptiveFormats":[${formats.joinToString(",")}]}}""",
    )

    @Test
    fun portraitVideoUsesYouTubeQualityInsteadOfPixelHeight() {
        val resolved = adaptive(
            videoJson(137, "video/mp4", "avc1.640028", 1080, 1920, "1080p"),
            audioJson(140, "audio/mp4", "mp4a.40.2", 128000),
        )

        assertEquals(listOf(1080), availableQualityHeights(resolved))
        assertEquals("1080p", buildYouTubeDownloadOptions(resolved).first().label)
    }

    @Test
    fun quickQualityFollowsWhatTheVideoProvides() {
        val resolved = adaptive(
            videoJson(135, "video/mp4", "avc1.4d401e", 854, 480, "480p"),
            videoJson(133, "video/mp4", "avc1.4d4015", 426, 240, "240p"),
            audioJson(140, "audio/mp4", "mp4a.40.2", 128000),
        )
        val best = YouTubeDownloadChoice.Merged(480, YouTubeVideoFormat.H264, 135, 140)

        assertEquals(best, adaptDownloadChoice(resolved, YouTubeDownloadChoice.Merged(1080)))
        assertEquals(best, adaptDownloadChoice(resolved, YouTubeDownloadChoice.VideoWithAudio()))
        assertEquals(
            YouTubeDownloadChoice.Merged(240, YouTubeVideoFormat.H264, 133, 140),
            adaptDownloadChoice(resolved, YouTubeDownloadChoice.Merged(144)),
        )
    }

    @Test
    fun highResolutionVp9MergesWithOpusIntoWebm() {
        val resolved = adaptive(
            videoJson(313, "video/webm", "vp9", 3840, 2160, "2160p"),
            videoJson(248, "video/webm", "vp9", 1920, 1080, "1080p"),
            audioJson(251, "audio/webm", "opus", 160000),
        )
        val choice = YouTubeDownloadChoice.Merged(2160, YouTubeVideoFormat.VP9, 313, 251)

        assertEquals(choice, buildYouTubeDownloadOptions(resolved).first().choice)
        assertEquals(
            "313/bestvideo[vcodec^=vp][ext=webm][format_note^=2160p]," +
                "251/bestaudio[format_id^=251-]/bestaudio[ext=webm]",
            ytDlpFormatSelector(choice),
        )
        assertNull(ytDlpSortOrder(choice))
        assertEquals("res:720", ytDlpSortOrder(YouTubeDownloadChoice.Merged(720)))
    }
}
