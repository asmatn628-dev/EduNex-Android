package edu.oakridge.campus.util

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.pdf.PdfDocument
import android.net.Uri
import android.util.Base64
import androidx.core.content.FileProvider
import edu.oakridge.campus.model.AttendanceRecord
import edu.oakridge.campus.model.ClassSection
import edu.oakridge.campus.model.FeeInvoice
import edu.oakridge.campus.model.GradeRecord
import edu.oakridge.campus.model.Institute
import edu.oakridge.campus.model.PdfDesignSettings
import edu.oakridge.campus.model.StudentRecord
import edu.oakridge.campus.model.computeStudentPositionsByPct
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.util.Locale

object PdfAndWhatsAppUtils {

    private fun parseHexColor(hex: String, fallback: Int): Int {
        return try {
            Color.parseColor(hex.trim())
        } catch (_: Exception) {
            fallback
        }
    }

    private fun drawMultiColorRibbon(
        canvas: android.graphics.Canvas,
        y: Float,
        width: Float,
        height: Float,
        design: PdfDesignSettings
    ) {
        if (!design.isPro || !design.multiColorRibbon) return
        val third = width / 3f
        val p1 = Paint().apply { color = parseHexColor(design.primaryColor, Color.rgb(27, 67, 50)) }
        val p2 = Paint().apply { color = parseHexColor(design.secondaryColor, Color.rgb(45, 106, 79)) }
        val p3 = Paint().apply { color = parseHexColor(design.accentColor, Color.rgb(217, 119, 6)) }
        canvas.drawRect(0f, y, third + 0.5f, y + height, p1)
        canvas.drawRect(third, y, third * 2f + 0.5f, y + height, p2)
        canvas.drawRect(third * 2f, y, width, y + height, p3)
    }

    private fun isFailingGrade(percentage: Double, letterGrade: String, passingScore: Double = 60.0): Boolean {
        val clean = letterGrade.trim().uppercase(Locale.US)
        if (clean == "F" || clean == "FAIL") return true
        return percentage < passingScore
    }

    fun openWhatsAppNotification(context: Context, phone: String, message: String) {
        val digits = phone.filter { it.isDigit() }
        val encoded = Uri.encode(message)
        val url = if (digits.length >= 7) {
            "https://wa.me/$digits?text=$encoded"
        } else {
            "https://wa.me/?text=$encoded"
        }
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url)).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(intent)
    }

    fun compressImageUriToDataUrl(context: Context, uri: Uri, maxSize: Int = 240): String? {
        return try {
            val stream = context.contentResolver.openInputStream(uri) ?: return null
            val original = stream.use { BitmapFactory.decodeStream(it) } ?: return null
            val width = original.width
            val height = original.height
            val scale = if (width >= height && width > maxSize) {
                maxSize.toFloat() / width.toFloat()
            } else if (height > width && height > maxSize) {
                maxSize.toFloat() / height.toFloat()
            } else {
                1f
            }
            val targetW = (width * scale).toInt().coerceAtLeast(1)
            val targetH = (height * scale).toInt().coerceAtLeast(1)
            val resized = Bitmap.createScaledBitmap(original, targetW, targetH, true)
            val out = ByteArrayOutputStream()
            resized.compress(Bitmap.CompressFormat.JPEG, 78, out)
            val b64 = Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP)
            "data:image/jpeg;base64,$b64"
        } catch (_: Exception) {
            null
        }
    }

    private fun decodeDataUrlBitmap(dataUrl: String?): Bitmap? {
        if (dataUrl.isNullOrBlank()) return null
        val commaIdx = dataUrl.indexOf(',')
        if (!dataUrl.startsWith("data:image/") || commaIdx < 0) return null
        return try {
            val raw = Base64.decode(dataUrl.substring(commaIdx + 1), Base64.DEFAULT)
            BitmapFactory.decodeByteArray(raw, 0, raw.size)
        } catch (_: Exception) {
            null
        }
    }

    fun exportReportCardPdf(
        context: Context,
        institute: Institute,
        student: StudentRecord,
        grades: List<GradeRecord>,
        designSettings: PdfDesignSettings = PdfDesignSettings(),
        positionLabel: String? = null,
        passingScore: Double = 60.0
    ): File {
        val pdf = PdfDocument()
        val pageInfo = PdfDocument.PageInfo.Builder(595, 842, 1).create()
        val page = pdf.startPage(pageInfo)
        val canvas = page.canvas

        val isPro = designSettings.isPro
        val showPositions = designSettings.effectiveShowPositions
        val highlightRed = designSettings.effectiveHighlightFailedRed
        val primaryInt = if (isPro) parseHexColor(designSettings.primaryColor, Color.rgb(27, 67, 50)) else Color.rgb(27, 67, 50)
        val accentInt = if (isPro) parseHexColor(designSettings.accentColor, Color.rgb(217, 119, 6)) else Color.rgb(217, 119, 6)
        val headerTextInt = if (isPro) parseHexColor(designSettings.headerTextColor, Color.rgb(250, 248, 244)) else Color.rgb(250, 248, 244)
        val failTextInt = Color.rgb(185, 28, 28)
        val failBgPaint = Paint().apply { color = Color.rgb(254, 242, 242) }
        val top1BgPaint = Paint().apply { color = Color.rgb(254, 243, 199) }
        val top1TextInt = Color.rgb(146, 64, 14)

        val headerPaint = Paint().apply { color = primaryInt }
        val titlePaint = Paint().apply {
            color = headerTextInt
            textSize = 18f
            isFakeBoldText = true
        }
        val bodyPaint = Paint().apply {
            color = Color.rgb(30, 41, 59)
            textSize = 11f
        }
        val boldPaint = Paint().apply {
            color = Color.rgb(30, 41, 59)
            textSize = 12f
            isFakeBoldText = true
        }
        val failBodyPaint = Paint().apply {
            color = failTextInt
            textSize = 11f
        }
        val failBoldPaint = Paint().apply {
            color = failTextInt
            textSize = 11f
            isFakeBoldText = true
        }

        canvas.drawRect(0f, 0f, 595f, 84f, headerPaint)
        drawMultiColorRibbon(canvas, 84f, 595f, 5f, designSettings)
        canvas.drawText(institute.name, 36f, 38f, titlePaint)
        titlePaint.textSize = 11f
        titlePaint.isFakeBoldText = false
        canvas.drawText("OFFICIAL REPORT CARD", 36f, 62f, titlePaint)

        val photoBitmap = decodeDataUrlBitmap(student.photoUrl)
        if (photoBitmap != null) {
            val dest = RectF(492f, 102f, 558f, 168f)
            canvas.drawBitmap(photoBitmap, null, dest, null)
        }

        canvas.drawText("Student: ${student.fullName} (${student.admissionNo})", 36f, 118f, boldPaint)
        canvas.drawText("Section: ${student.section}  |  Guardian: ${student.guardianName}", 36f, 138f, bodyPaint)

        val avgPct = if (grades.isNotEmpty()) grades.map { it.percentage }.average() else 0.0
        val avgGpa = if (grades.isNotEmpty()) grades.map { it.gpaPoints }.average() else 0.0
        val overallFail = grades.isNotEmpty() && isFailingGrade(avgPct, if (avgPct < passingScore) "F" else "P", passingScore)
        val summaryPaint = if (highlightRed && overallFail) {
            Paint().apply { color = failTextInt; textSize = 12f; isFakeBoldText = true }
        } else {
            boldPaint
        }
        canvas.drawText(
            "Cumulative Average: ${String.format(Locale.US, "%.1f", avgPct)}%   |   GPA: ${String.format(Locale.US, "%.2f", avgGpa)} / 4.00",
            36f,
            162f,
            summaryPaint
        )

        var headerEndY = 204f
        if (showPositions && !positionLabel.isNullOrBlank()) {
            val isTop1 = positionLabel == "1st"
            val badgePaint = if (isTop1) top1BgPaint else Paint().apply { color = Color.rgb(243, 239, 230) }
            val badgeStroke = Paint().apply { color = accentInt; style = Paint.Style.STROKE; strokeWidth = 1f }
            val badgeRect = RectF(36f, 174f, 176f, 196f)
            canvas.drawRoundRect(badgeRect, 6f, 6f, badgePaint)
            canvas.drawRoundRect(badgeRect, 6f, 6f, badgeStroke)
            val badgeTextPaint = Paint().apply {
                color = if (isTop1) top1TextInt else primaryInt
                textSize = 10.5f
                isFakeBoldText = true
            }
            canvas.drawText("Position: $positionLabel", 48f, 189f, badgeTextPaint)
            headerEndY = 222f
        }

        var y = headerEndY
        canvas.drawText("Subject", 36f, y, boldPaint)
        canvas.drawText("Assessment", 170f, y, boldPaint)
        canvas.drawText("Score", 360f, y, boldPaint)
        canvas.drawText("Grade", 445f, y, boldPaint)
        canvas.drawText("GPA", 510f, y, boldPaint)
        y += 20f

        for (g in grades.take(22)) {
            val rowFail = highlightRed && isFailingGrade(g.percentage, g.letterGrade, passingScore)
            if (rowFail) {
                canvas.drawRect(30f, y - 13f, 565f, y + 6f, failBgPaint)
            }
            val rowPaint = if (rowFail) failBodyPaint else bodyPaint
            val rowBold = if (rowFail) failBoldPaint else boldPaint
            canvas.drawText(g.subject.take(20), 36f, y, rowPaint)
            canvas.drawText(g.assessmentName.take(28), 170f, y, rowPaint)
            canvas.drawText("${g.score.toInt()}/${g.maxScore.toInt()} (${g.percentage.toInt()}%)", 360f, y, rowPaint)
            canvas.drawText(g.letterGrade, 445f, y, rowBold)
            canvas.drawText(String.format(Locale.US, "%.1f", g.gpaPoints), 510f, y, rowPaint)
            y += 22f
        }

        pdf.finishPage(page)
        val safeAdmission = student.admissionNo.ifBlank { student.id }.replace(Regex("[^A-Za-z0-9_-]"), "_")
        val outFile = File(context.cacheDir, "${safeAdmission}_Report_Card.pdf")
        FileOutputStream(outFile).use { pdf.writeTo(it) }
        pdf.close()
        return outFile
    }

    fun exportSectionResultPdf(
        context: Context,
        institute: Institute,
        classSection: ClassSection,
        students: List<StudentRecord>,
        grades: List<GradeRecord>,
        designSettings: PdfDesignSettings = PdfDesignSettings(),
        passingScore: Double = 60.0
    ): File {
        val pdf = PdfDocument()
        val pageInfo = PdfDocument.PageInfo.Builder(595, 842, 1).create()
        val page = pdf.startPage(pageInfo)
        val canvas = page.canvas

        val isPro = designSettings.isPro
        val showPositions = designSettings.effectiveShowPositions
        val highlightRed = designSettings.effectiveHighlightFailedRed
        val primaryInt = if (isPro) parseHexColor(designSettings.primaryColor, Color.rgb(27, 67, 50)) else Color.rgb(27, 67, 50)
        val headerTextInt = if (isPro) parseHexColor(designSettings.headerTextColor, Color.rgb(250, 248, 244)) else Color.rgb(250, 248, 244)
        val failTextInt = Color.rgb(185, 28, 28)
        val failBgPaint = Paint().apply { color = Color.rgb(254, 242, 242) }
        val top1BgPaint = Paint().apply { color = Color.rgb(254, 243, 199) }
        val top1TextInt = Color.rgb(146, 64, 14)

        val headerPaint = Paint().apply { color = primaryInt }
        val titlePaint = Paint().apply { color = headerTextInt; textSize = 18f; isFakeBoldText = true }
        val bodyPaint = Paint().apply { color = Color.rgb(30, 41, 59); textSize = 10.5f }
        val boldPaint = Paint().apply { color = Color.rgb(30, 41, 59); textSize = 10.5f; isFakeBoldText = true }
        val failBodyPaint = Paint().apply { color = failTextInt; textSize = 10.5f }
        val failBoldPaint = Paint().apply { color = failTextInt; textSize = 10.5f; isFakeBoldText = true }

        canvas.drawRect(0f, 0f, 595f, 82f, headerPaint)
        drawMultiColorRibbon(canvas, 82f, 595f, 5f, designSettings)
        canvas.drawText(institute.name, 36f, 36f, titlePaint)
        titlePaint.textSize = 11f
        titlePaint.isFakeBoldText = false
        canvas.drawText("RESULT SHEET · ${classSection.name}", 36f, 60f, titlePaint)

        data class SummaryRow(val student: StudentRecord, val count: Int, val avgPct: Double, val avgGpa: Double)
        val rows = students.map { stu ->
            val sg = grades.filter { it.studentId == stu.id }
            SummaryRow(
                student = stu,
                count = sg.size,
                avgPct = if (sg.isNotEmpty()) Math.round(sg.map { it.percentage }.average() * 10.0) / 10.0 else 0.0,
                avgGpa = if (sg.isNotEmpty()) Math.round(sg.map { it.gpaPoints }.average() * 100.0) / 100.0 else 0.0
            )
        }
        val pctMap = rows.filter { it.count > 0 }.associate { it.student.id to it.avgPct }
        val positions = if (showPositions) computeStudentPositionsByPct(pctMap) else emptyMap()
        val ordered = if (showPositions) {
            rows.sortedWith(compareByDescending<SummaryRow> { it.count > 0 }.thenByDescending { it.avgPct })
        } else rows

        var y = 116f
        if (showPositions) canvas.drawText("Pos", 36f, y, boldPaint)
        canvas.drawText("Roll", if (showPositions) 78f else 36f, y, boldPaint)
        canvas.drawText("Student Name", if (showPositions) 122f else 84f, y, boldPaint)
        canvas.drawText("Avg %", 355f, y, boldPaint)
        canvas.drawText("GPA", 425f, y, boldPaint)
        canvas.drawText("Status", 495f, y, boldPaint)
        y += 20f

        for (r in ordered.take(28)) {
            val pos = positions[r.student.id] ?: "—"
            val rowFail = highlightRed && r.count > 0 && isFailingGrade(r.avgPct, if (r.avgPct < passingScore) "F" else "P", passingScore)
            if (rowFail) {
                canvas.drawRect(30f, y - 13f, 565f, y + 6f, failBgPaint)
            } else if (showPositions && pos == "1st") {
                canvas.drawRect(30f, y - 13f, 565f, y + 6f, top1BgPaint)
            }
            val rowPaint = if (rowFail) failBodyPaint else bodyPaint
            val rowBold = if (rowFail) failBoldPaint else if (showPositions && pos == "1st") Paint().apply { color = top1TextInt; textSize = 10.5f; isFakeBoldText = true } else boldPaint
            if (showPositions) canvas.drawText(pos, 36f, y, rowBold)
            canvas.drawText(r.student.rollNo.ifBlank { "—" }.take(6), if (showPositions) 78f else 36f, y, rowPaint)
            canvas.drawText(r.student.fullName.take(28), if (showPositions) 122f else 84f, y, rowPaint)
            canvas.drawText(if (r.count > 0) "${r.avgPct}%" else "—", 355f, y, rowBold)
            canvas.drawText(if (r.count > 0) String.format(Locale.US, "%.2f", r.avgGpa) else "—", 425f, y, rowPaint)
            val status = if (r.count == 0) "—" else if (r.avgPct < passingScore) "FAIL" else "PASS"
            canvas.drawText(status, 495f, y, rowBold)
            y += 22f
        }

        pdf.finishPage(page)
        val safeName = classSection.name.replace(Regex("[^A-Za-z0-9_-]"), "_")
        val outFile = File(context.cacheDir, "${safeName}_Result_Sheet.pdf")
        FileOutputStream(outFile).use { pdf.writeTo(it) }
        pdf.close()
        return outFile
    }

    fun exportAttendanceReportPdf(
        context: Context,
        institute: Institute,
        date: String,
        students: List<StudentRecord>,
        classes: List<ClassSection>,
        records: List<AttendanceRecord>
    ): File {
        val pdf = PdfDocument()
        val pageInfo = PdfDocument.PageInfo.Builder(595, 842, 1).create()
        val page = pdf.startPage(pageInfo)
        val canvas = page.canvas

        val headerPaint = Paint().apply { color = Color.rgb(27, 67, 50) }
        val titlePaint = Paint().apply {
            color = Color.rgb(250, 248, 244)
            textSize = 18f
            isFakeBoldText = true
        }
        val bodyPaint = Paint().apply { color = Color.rgb(30, 41, 59); textSize = 10.5f }
        val boldPaint = Paint().apply { color = Color.rgb(30, 41, 59); textSize = 11f; isFakeBoldText = true }

        canvas.drawRect(0f, 0f, 595f, 80f, headerPaint)
        canvas.drawText(institute.name, 36f, 36f, titlePaint)
        titlePaint.textSize = 11f
        titlePaint.isFakeBoldText = false
        canvas.drawText("DAILY ATTENDANCE REGISTER · $date", 36f, 58f, titlePaint)

        val classMap = classes.associateBy { it.id }
        val attMap = records.filter { it.date == date }.associateBy { it.studentId }
        var y = 112f
        canvas.drawText("Student", 36f, y, boldPaint)
        canvas.drawText("Class / Section", 210f, y, boldPaint)
        canvas.drawText("Status", 360f, y, boldPaint)
        canvas.drawText("Note", 435f, y, boldPaint)
        y += 20f

        for (stu in students.take(28)) {
            val rec = attMap[stu.id]
            val rawStatus = rec?.status ?: "unmarked"
            val status = if (rawStatus.equals("excused", ignoreCase = true)) "LEAVE" else rawStatus.uppercase(Locale.US)
            canvas.drawText(stu.fullName.take(24), 36f, y, bodyPaint)
            canvas.drawText((classMap[stu.classId]?.name ?: stu.section).take(22), 210f, y, bodyPaint)
            canvas.drawText(status, 360f, y, boldPaint)
            canvas.drawText((rec?.note ?: "—").take(22), 435f, y, bodyPaint)
            y += 22f
        }

        pdf.finishPage(page)
        val outFile = File(context.cacheDir, "Attendance_$date.pdf")
        FileOutputStream(outFile).use { pdf.writeTo(it) }
        pdf.close()
        return outFile
    }

    fun exportFeeLedgerPdf(
        context: Context,
        institute: Institute,
        invoices: List<FeeInvoice>,
        students: List<StudentRecord>
    ): File {
        val pdf = PdfDocument()
        val pageInfo = PdfDocument.PageInfo.Builder(595, 842, 1).create()
        val page = pdf.startPage(pageInfo)
        val canvas = page.canvas

        val headerPaint = Paint().apply { color = Color.rgb(27, 67, 50) }
        val titlePaint = Paint().apply {
            color = Color.rgb(250, 248, 244)
            textSize = 18f
            isFakeBoldText = true
        }
        val bodyPaint = Paint().apply { color = Color.rgb(30, 41, 59); textSize = 10.5f }
        val boldPaint = Paint().apply { color = Color.rgb(30, 41, 59); textSize = 11f; isFakeBoldText = true }

        canvas.drawRect(0f, 0f, 595f, 80f, headerPaint)
        canvas.drawText(institute.name, 36f, 36f, titlePaint)
        titlePaint.textSize = 11f
        titlePaint.isFakeBoldText = false
        canvas.drawText("FEE LEDGER REPORT", 36f, 58f, titlePaint)

        val stuMap = students.associateBy { it.id }
        var y = 112f
        canvas.drawText("Student", 36f, y, boldPaint)
        canvas.drawText("Invoice", 185f, y, boldPaint)
        canvas.drawText("Paid / Due", 365f, y, boldPaint)
        canvas.drawText("Status", 495f, y, boldPaint)
        y += 20f

        for (inv in invoices.take(28)) {
            val name = stuMap[inv.studentId]?.fullName ?: "Student"
            canvas.drawText(name.take(22), 36f, y, bodyPaint)
            canvas.drawText(inv.title.take(26), 185f, y, bodyPaint)
            canvas.drawText("Rs ${inv.amountPaid.toInt()} / Rs ${inv.amountDue.toInt()}", 365f, y, bodyPaint)
            canvas.drawText(inv.status.uppercase(Locale.US), 495f, y, boldPaint)
            y += 22f
        }

        pdf.finishPage(page)
        val outFile = File(context.cacheDir, "Fee_Ledger.pdf")
        FileOutputStream(outFile).use { pdf.writeTo(it) }
        pdf.close()
        return outFile
    }

    fun exportStudentsDirectoryPdf(
        context: Context,
        institute: Institute,
        students: List<StudentRecord>,
        classes: List<ClassSection>
    ): File {
        val pdf = PdfDocument()
        val pageInfo = PdfDocument.PageInfo.Builder(595, 842, 1).create()
        val page = pdf.startPage(pageInfo)
        val canvas = page.canvas

        val headerPaint = Paint().apply { color = Color.rgb(27, 67, 50) }
        val titlePaint = Paint().apply {
            color = Color.rgb(250, 248, 244)
            textSize = 18f
            isFakeBoldText = true
        }
        val bodyPaint = Paint().apply { color = Color.rgb(30, 41, 59); textSize = 10.5f }
        val boldPaint = Paint().apply { color = Color.rgb(30, 41, 59); textSize = 11f; isFakeBoldText = true }

        canvas.drawRect(0f, 0f, 595f, 80f, headerPaint)
        canvas.drawText(institute.name, 36f, 36f, titlePaint)
        titlePaint.textSize = 11f
        titlePaint.isFakeBoldText = false
        canvas.drawText("STUDENT DIRECTORY (${students.size})", 36f, 58f, titlePaint)

        val classMap = classes.associateBy { it.id }
        var y = 112f
        canvas.drawText("Roll", 36f, y, boldPaint)
        canvas.drawText("Student", 82f, y, boldPaint)
        canvas.drawText("Class / Section", 230f, y, boldPaint)
        canvas.drawText("Parent", 365f, y, boldPaint)
        canvas.drawText("Phone", 475f, y, boldPaint)
        y += 20f

        for (stu in students.take(28)) {
            canvas.drawText(stu.rollNo.take(6), 36f, y, bodyPaint)
            canvas.drawText(stu.fullName.take(22), 82f, y, bodyPaint)
            canvas.drawText((classMap[stu.classId]?.name ?: stu.section).take(20), 230f, y, bodyPaint)
            canvas.drawText(stu.guardianName.ifBlank { "—" }.take(16), 365f, y, bodyPaint)
            canvas.drawText(stu.phone.ifBlank { stu.guardianPhone }.ifBlank { "—" }.take(15), 475f, y, bodyPaint)
            y += 22f
        }

        pdf.finishPage(page)
        val outFile = File(context.cacheDir, "Student_Directory.pdf")
        FileOutputStream(outFile).use { pdf.writeTo(it) }
        pdf.close()
        return outFile
    }

    fun sharePdf(context: Context, file: File, subject: String) {
        val uri = FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            file
        )
        val shareIntent = Intent(Intent.ACTION_SEND).apply {
            type = "application/pdf"
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_SUBJECT, subject)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        val chooser = Intent.createChooser(shareIntent, "Share PDF").apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(chooser)
    }

    fun shareReportCardPdf(context: Context, file: File, studentName: String) {
        sharePdf(context, file, "Report Card - $studentName")
    }
}
