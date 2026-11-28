package ai.glimpse.perception

import ai.glimpse.common.ConfidenceLevel
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.time.LocalDate

class PerceptionSafetyTest {

    private val today = LocalDate.of(2026, 11, 27)

    // --- Router table (PRD §8.2) ---

    @Test
    fun `currency and private requests never leave the device`() {
        val router = PerceptionRouter()
        assertTrue(router.route(PerceptionQueryKind.CURRENCY).onDeviceOnly)
        assertEquals(listOf(PerceptionTier.ON_DEVICE), router.route(PerceptionQueryKind.SCENE, offline = true).tiers)
        assertTrue(router.route(PerceptionQueryKind.SCENE, privateMode = true).onDeviceOnly)
    }

    @Test
    fun `traffic signal is lab only`() {
        val route = PerceptionRouter().route(PerceptionQueryKind.TRAFFIC_SIGNAL)
        assertFalse(PerceptionRouter(hazardLabBetaEnabled = false).isAllowed(route))
        assertTrue(PerceptionRouter(hazardLabBetaEnabled = true).isAllowed(route))
    }

    @Test
    fun `classifies Hinglish look requests`() {
        val router = PerceptionRouter()
        assertEquals(PerceptionQueryKind.CURRENCY, router.classify("ye kaunsa note hai"))
        assertEquals(PerceptionQueryKind.MEDICINE, router.classify("ye dawai kaunsi hai"))
        assertEquals(PerceptionQueryKind.EXPIRY, router.classify("is the milk expired?"))
        assertEquals(PerceptionQueryKind.SCENE, router.classify("what's in front of me"))
    }

    // --- Answer shaping and hard lines ---

    @Test
    fun `headline is at most 12 words and detail holds the rest`() {
        val shaped = AnswerShaper().shape(
            "A wooden kitchen table with a steel plate, two cups, a jar of pickle and a newspaper on it",
            null, ConfidenceLevel.SURE,
        )
        assertTrue(shaped.headline.split(" ").size <= 12, shaped.headline)
        assertTrue(shaped.detail!!.contains("newspaper"))
    }

    @Test
    fun `absence and crossing verdicts are stripped`() {
        val g = SafetyLanguageGuard.check("A road with parked cars. It is safe to cross. There are no stairs.")
        assertEquals("A road with parked cars.", g.text)
        assertTrue(g.blocked)
        assertTrue(g.reasons.containsAll(listOf("safety_verdict", "absence_claim")))
    }

    @Test
    fun `dosage advice is stripped and dosage questions detected`() {
        assertEquals("This is Crocin 650.", SafetyLanguageGuard.check("This is Crocin 650. Take 2 tablets twice a day.").text)
        assertTrue(SafetyLanguageGuard.isDosageQuestion("how many tablets should I take"))
        assertTrue(SafetyLanguageGuard.isDosageQuestion("kitni goli leni hai"))
        assertFalse(SafetyLanguageGuard.isDosageQuestion("what is this medicine"))
    }

    @Test
    fun `cant tell on critical domain offers a human`() {
        val shaped = AnswerShaper().shape("₹500", null, ConfidenceLevel.CANT_TELL, AnswerDomain.CRITICAL, "Move closer to the window.")
        assertEquals("I can't tell. Move closer to the window.", shaped.headline)
        assertTrue(shaped.offerHuman)
    }

    @Test
    fun `weakest signal bounds confidence`() {
        val scorer = ConfidenceScorer()
        val good = ConfidenceSignals(detectorScore = 0.97f, ocrCharConfidence = 0.96f, quality = FrameQuality(0.95f, 0.5f))
        assertEquals(ConfidenceLevel.SURE, scorer.level(good, AnswerDomain.CRITICAL))
        val blurry = good.copy(quality = FrameQuality(0.2f, 0.5f))
        assertEquals(ConfidenceLevel.CANT_TELL, scorer.level(blurry, AnswerDomain.CRITICAL))
    }

    // --- Expiry finder ---

    @Test
    fun `expiry computed only from parsed labelled date`() {
        val f = ExpiryFinder()
        assertEquals("Expired 2 days ago.", f.find("TONED MILK\nUSE BY 25/11/26", today).spoken)
        assertEquals("Expires today.", f.find("EXP 27.11.2026", today).spoken)
        assertEquals("Expires in 34 days, on 31 Dec 2026.", f.find("Exp. Date: DEC 2026", today).spoken)
        assertEquals("Best before 31 Jan 2027.", f.find("Best Before 01/2027", today).spoken)
    }

    @Test
    fun `shelf life from manufacture date never reads mfg as expiry`() {
        val r = ExpiryFinder().find("MFG: 03/2026\nBest before 6 months from manufacture", today)
        assertEquals(LocalDate.of(2026, 9, 30), r.date)
        assertTrue(r.spoken.startsWith("Past its best-before"), r.spoken)
    }

    @Test
    fun `only a manufacture date is cant tell`() {
        val r = ExpiryFinder().find("PKD 10/10/2026", today)
        assertEquals(ConfidenceLevel.CANT_TELL, r.confidence)
        assertNull(r.date)
    }

    @Test
    fun `ambiguous day-month that flips the verdict is not sure`() {
        // 11/12/26 is 11 Dec (not expired) or 12 Nov (expired) depending on order.
        val r = ExpiryFinder().find("EXP 11/12/26", today)
        assertEquals(ConfidenceLevel.PROBABLY, r.confidence)
    }

    @Test
    fun `no date found`() {
        assertEquals(ConfidenceLevel.CANT_TELL, ExpiryFinder().find("Amul Taaza toned milk", today).confidence)
    }

    // --- Medicine ---

    private val meds = MedicineMatcher(
        listOf(Prescription("Telma", "40 mg", listOf("telmisartan")), Prescription("Glycomet", "500 mg"), Prescription("Thyronorm", "50 mcg")),
    )

    private fun ocr(text: String, conf: Float = 0.92f) = OcrResult(text.lines().map { OcrLine(it, conf) })

    @Test
    fun `matching medicine and strength is on list`() {
        val m = meds.match(ocr("TELMA 40\nTelmisartan Tablets IP 40 mg"))
        assertEquals(MedicineMatchKind.ON_LIST, m.kind)
        assertEquals(ConfidenceLevel.SURE, m.confidence)
        assertTrue(m.spelledName!!.startsWith("capital T for Tiger"))
    }

    @Test
    fun `strength mismatch is always flagged`() {
        val m = meds.match(ocr("TELMA 80\nTelmisartan Tablets IP 80 mg"))
        assertEquals(MedicineMatchKind.STRENGTH_MISMATCH, m.kind)
        assertTrue(m.isFlagged)
        assertEquals("Careful: this says Telma 80 mg. Your list has Telma 40 mg.", m.spoken)
    }

    @Test
    fun `unknown medicine is flagged as not on list`() {
        val m = meds.match(ocr("Crocin 650\nParacetamol Tablets IP 650 mg"))
        assertEquals(MedicineMatchKind.NOT_ON_LIST, m.kind)
        assertTrue(m.isFlagged)
    }

    @Test
    fun `low OCR confidence is unreadable and offers a human`() {
        val m = meds.match(ocr("T?lm 4?", conf = 0.3f))
        assertEquals(MedicineMatchKind.UNREADABLE, m.kind)
        assertTrue(m.offerHuman)
    }

    @Test
    fun `seeded mismatch suite is fully flagged`() {
        val seeded = listOf("TELMA 20 20 mg", "GLYCOMET 1000 1000 mg", "Thyronorm 100 mcg", "Dolo 650 650 mg", "Pan 40 40 mg")
        seeded.forEach { assertTrue(meds.match(ocr(it)).isFlagged, it) }
    }

    // --- Framing ---

    @Test
    fun `framing guides then auto captures`() {
        val fa = FramingAssistant()
        val q = FrameQuality(0.9f, 0.5f)
        assertEquals("Move left.", fa.onFrame(BoundingBox(0.05f, 0.3f, 0.35f, 0.7f), q).instruction)
        assertEquals("Tilt up.", fa.onFrame(BoundingBox(0.3f, 0.0f, 0.7f, 0.5f), q).instruction)
        val centered = BoundingBox(0.25f, 0.25f, 0.75f, 0.75f)
        assertFalse(fa.onFrame(centered, q).captureNow)
        assertFalse(fa.onFrame(centered, q).captureNow)
        assertTrue(fa.onFrame(centered, q).captureNow)
    }

    @Test
    fun `photo coach names a cut off head`() {
        val coach = PhotoCoach()
        val g = coach.onFrame(listOf(PhotoCoach.Face(BoundingBox(0.4f, 0f, 0.6f, 0.2f), "Mom")), FrameQuality(0.9f, 0.5f))
        assertEquals("Mom's head is cut off. Move up.", g.instruction)
    }

    // --- Watchers ---

    @Test
    fun `bus watcher needs three matching frames and never matches 534A`() {
        val w = Watcher(WatchTarget.BusRoute("534"))
        assertNull(w.onFrame(1, listOf("534A")))
        assertNull(w.onFrame(2, listOf("५३४")))
        assertNull(w.onFrame(3, listOf("534")))
        assertEquals("Bus 534 is here.", w.onFrame(4, listOf("534", "Nehru Place"))!!.spoken)
    }

    @Test
    fun `plate watcher tolerates spacing and O vs 0`() {
        val w = Watcher(WatchTarget.VehiclePlate("DL1CAB1234"))
        repeat(2) { assertNull(w.onFrame(it.toLong(), listOf("DL 1C", "AB 1234"))) }
        assertTrue(w.onFrame(3, listOf("DL1CAB 1234")) != null)
    }

    @Test
    fun `parses watcher requests`() {
        assertEquals(WatchTarget.BusRoute("534"), WatcherSet.parseRequest("tell me when bus 534 comes"))
        assertEquals(WatchTarget.BusRoute("764"), WatcherSet.parseRequest("764 wali bus aaye to batana"))
        assertEquals(WatchTarget.VehiclePlate("KA05MN4321"), WatcherSet.parseRequest("buzz when plate KA 05 MN 4321 is in frame"))
    }

    // --- Displays, tables, thermal, hazard, Live ---

    @Test
    fun `seven segment glucometer reading`() {
        val one = SegmentCell(setOf('b', 'c'))
        val four = SegmentCell(setOf('f', 'g', 'b', 'c'))
        val two = SegmentCell(setOf('a', 'b', 'g', 'e', 'd'))
        assertEquals("142 mg/dL.", SevenSegmentReader.read(listOf(one, four, two), "mg/dL").spoken)
        assertEquals(ConfidenceLevel.CANT_TELL, SevenSegmentReader.read(listOf(SegmentCell(setOf('a', 'e')))).confidence)
    }

    @Test
    fun `table navigator speaks headers with values`() {
        val nav = TableNavigator(ExtractedTable("Q3 revenue", listOf("City", "Growth"), listOf(listOf("Pune", "18%"), listOf("Delhi", "12%"))))
        assertEquals("Q3 revenue: 2 rows, 2 columns. Columns: City, Growth.", nav.overview())
        assertEquals("Pune, Growth: 18%.", nav.next())
        assertEquals("Delhi, Growth: 12%.", nav.down())
        assertTrue(nav.down().startsWith("Edge of table."))
    }

    @Test
    fun `thermal degradation is always announced`() {
        val gov = ThermalGovernor()
        assertEquals("Phone is warm. Camera checks will be a little slower.", gov.onThermal(ThermalLevel.MODERATE).announcement)
        assertEquals("Phone is hot. Hazard detection reduced.", gov.onThermal(ThermalLevel.SEVERE).announcement)
        assertEquals("Phone is very hot. Camera watching is paused until it cools.", gov.onThermal(ThermalLevel.CRITICAL).announcement)
        assertTrue(gov.onThermal(ThermalLevel.NONE).announcement!!.contains("cooled"))
    }

    @Test
    fun `hazard lab is silent unless enrolled and never says clear`() {
        val dets = listOf(Detection("open_drain", 0.9f, BoundingBox(0.3f, 0.7f, 0.6f, 0.9f)))
        val budget = ThermalGovernor().current
        assertTrue(HazardLab(labBetaEnrolled = false).cuesFor(dets, budget).isEmpty())
        assertEquals(listOf(HazardCue.DROP_OFF), HazardLab(labBetaEnrolled = true).cuesFor(dets, budget))
        assertTrue(HazardLab(true).startDisclaimer.contains("No beep does not mean the path is safe"))
    }

    @Test
    fun `short text needs OCR and cloud agreement for sure`() {
        val o = ocr("PLATFORM 3")
        assertEquals(ConfidenceLevel.SURE, ShortTextReader.reconcile(o, "Platform 3").confidence)
        assertEquals(ConfidenceLevel.PROBABLY, ShortTextReader.reconcile(o, "Platform 8 to Rajiv Chowk").confidence)
    }

    @Test
    fun `document reader rejects outlines that drop lines`() {
        val o = ocr("Line A\nLine B\nLine C")
        assertEquals(listOf("Line C", "Line A", "Line B"), DocumentReader.order(o, DocumentReader.Outline(emptyList(), listOf(2, 0, 1))))
        assertEquals(listOf("Line A", "Line B", "Line C"), DocumentReader.order(o, DocumentReader.Outline(emptyList(), listOf(2))))
    }

    @Test
    fun `faces and screens are blurred unless asked about`() {
        val dets = listOf(Detection("face", 0.9f, BoundingBox(0f, 0f, 0.1f, 0.1f)), Detection("laptop", 0.9f, BoundingBox(0.5f, 0.5f, 0.9f, 0.9f)))
        assertEquals(2, RedactionPlanner.boxesToBlur(dets, "what's on the table").size)
        assertEquals(1, RedactionPlanner.boxesToBlur(dets, "who is this person").size)
    }

    @Test
    fun `colours use plain names`() {
        assertEquals("navy", ColorNamer.name(20, 30, 90))
        assertEquals("red", ColorNamer.name(220, 30, 30))
        assertEquals("white", ColorNamer.name(250, 250, 250))
        assertTrue(ColorNamer.goesWith("blue").contains("white"))
    }

    @Test
    fun `payment screenshot triage is never treated as proof`() {
        val triage = ImageTriage(ai.glimpse.llm.FakeLlmClient())
        val spoken = triage.render(TriageModelOutput(ImageCategory.PAYMENT_SCREENSHOT, "payment done", amountRupees = 2000, fromName = "Anil"))
        assertEquals("Payment screenshot ₹2,000 from Anil. Not proof of payment; check your bank app.", spoken)
        assertEquals("Meme: cat sitting in a lunchbox.", triage.render(TriageModelOutput(ImageCategory.MEME, "cat sitting in a lunchbox today")))
    }
}

class HeadMountedFramingTest {
    @Test
    fun `glasses guidance talks about the head, not the phone`() {
        val fa = FramingAssistant(phrasing = FramingPhrasing.HEAD_MOUNTED)
        val q = FrameQuality(0.9f, 0.5f)
        assertEquals("Turn your head left.", fa.onFrame(BoundingBox(0.05f, 0.3f, 0.35f, 0.7f), q).instruction)
        assertEquals("Look up a little.", fa.onFrame(BoundingBox(0.3f, 0.0f, 0.7f, 0.5f), q).instruction)
        assertEquals("Keep your head still.", fa.onFrame(BoundingBox(0.25f, 0.25f, 0.75f, 0.75f), q).instruction)
        assertEquals("I can't see it. Turn your head slowly.", FramingAssistant(phrasing = FramingPhrasing.HEAD_MOUNTED).onFrame(null, q).instruction)
    }
}
