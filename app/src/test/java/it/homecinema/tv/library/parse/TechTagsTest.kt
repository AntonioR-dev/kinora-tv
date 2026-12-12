package it.homecinema.tv.library.parse

import it.homecinema.tv.ui.catalog.TechInfo
import org.junit.Assert.assertEquals
import org.junit.Test

class TechTagsTest {
    @Test fun backToTheFutureTrilogy() {
        val t = TechTags.fromFileName("Back.to.the.Future.The Ultimate Trilogy.2160p.UHD.BluRay.x265.10bit.HDR.DTS-MeM")
        assertEquals(TechInfo("4K", "HDR", "DTS", null, emptyList(), emptyList()), t)
    }

    @Test fun killersDvBeatsHdr10Plus() {
        val t = TechTags.fromFileName("Killers.of.the.Flower.Moon.2023.2160p.HDR10Plus.DV.WEBRip.6CH.x265.HEVC-PSA")
        assertEquals(TechInfo("4K", "DV", null, "5.1", emptyList(), emptyList()), t)
    }

    @Test fun theCrown() {
        val t = TechTags.fromFileName("The.Crown.S06.ITA.ENG.1080p.NF.WEB-DLMux.DDP5.1.H264-MeM.GP")
        assertEquals(TechInfo("1080p", null, "DD+", "5.1", listOf("IT", "EN"), emptyList()), t)
    }

    @Test fun aCompleteUnknown() {
        val t = TechTags.fromFileName("A.Complete.Unknown.2024.iTA.ENG.AC3.1080p")
        assertEquals(TechInfo("1080p", null, "DD", null, listOf("IT", "EN"), emptyList()), t)
    }

    @Test fun subtitlesAfterSub() {
        val t = TechTags.fromFileName("The Secret Woman (2026) 1080p H264 iTA EnG Dan AC3 Sub iTA EnG Dan-MIRCrew.mkv")
        assertEquals(TechInfo("1080p", null, "DD", null, listOf("IT", "EN", "DA"), listOf("IT", "EN", "DA")), t)
    }

    @Test fun subitaAndSubDash() {
        assertEquals(listOf("IT"), TechTags.fromFileName("Film.2020.1080p.SUBITA.mkv").subLangs)
        val t = TechTags.fromFileName("Film.2020.720p.ENG.SUB-ITA.mkv")
        assertEquals("720p", t.resolution)
        assertEquals(listOf("EN"), t.audioLangs)
        assertEquals(listOf("IT"), t.subLangs)
    }

    @Test fun titleWordsDoNotCount() {
        // "It" is the title, so is "Dan": reading starts only from the first tag.
        assertEquals(listOf("IT", "EN"), TechTags.fromFileName("It.2017.iTA.ENG.1080p").audioLangs)
        assertEquals(TechInfo.EMPTY, TechTags.fromFileName("Dan Ita"))
        assertEquals(TechInfo.EMPTY, TechTags.fromFileName("Black bag"))
    }

    @Test fun audioAndChannels() {
        assertEquals("DTS-HD MA", TechTags.fromFileName("Film.2019.2160p.BluRay.REMUX.DTS-HD.MA.7.1-X").audio)
        assertEquals("7.1", TechTags.fromFileName("Film.2019.2160p.BluRay.REMUX.DTS-HD.MA.7.1-X").channels)
        assertEquals("Atmos", TechTags.fromFileName("Film.2019.2160p.BluRay.TrueHD.7.1.Atmos-X").audio)
        assertEquals("DD+", TechTags.fromFileName("Film.2019.1080p.WEB-DL.EAC3.mkv").audio)
        assertEquals("DD+", TechTags.fromFileName("Film.2019.1080p.WEB-DL.DD+5.1.mkv").audio)
        assertEquals("5.1", TechTags.fromFileName("Film.2019.1080p.WEB-DL.DD+5.1.mkv").channels)
        assertEquals("DD", TechTags.fromFileName("Film.2019.1080p.DD5.1.mkv").audio)
        assertEquals("AAC", TechTags.fromFileName("Film.2019.720p.AAC2.0.mkv").audio)
        assertEquals(null, TechTags.fromFileName("Film.2019.720p.AAC2.0.mkv").channels)
    }

    @Test fun hdr() {
        assertEquals("HDR10+", TechTags.fromFileName("Film.2021.2160p.HDR10+.x265").hdr)
        assertEquals("HDR10", TechTags.fromFileName("Film.2021.2160p.HDR10.x265").hdr)
        assertEquals("DV", TechTags.fromFileName("Film.2021.2160p.DoVi.x265").hdr)
        assertEquals("4K", TechTags.fromFileName("Film.2021.UHD.x265").resolution)
    }
}
