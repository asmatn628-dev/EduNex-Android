package edu.oakridge.campus.model

data class PublicInstitute(
    val id: String,
    val name: String,
    val instituteType: String = "School",
    val code: String,
    val tagline: String = "",
    val academicYear: String = "",
    val logoUrl: String = "",
    val studentCount: Int = 0
)

data class Institute(
    val id: String,
    val name: String,
    val instituteType: String = "School",
    val code: String,
    val tagline: String = "",
    val address: String = "",
    val phone: String = "",
    val email: String = "",
    val academicYear: String = "",
    val logoUrl: String = "",
    val classCatalog: List<String> = emptyList(),
    val classDefaultFees: Map<String, Double> = emptyMap()
)

data class SessionUser(
    val id: String,
    val instituteId: String,
    val displayName: String,
    val email: String = "",
    val phone: String = "",
    val title: String = "",
    val role: String,
    val linkedStudentIds: List<String> = emptyList(),
    val teacherId: String? = null,
    val studentId: String? = null,
    val mustChangePassword: Boolean = false
)

data class AuthResponse(
    val token: String,
    val user: SessionUser,
    val institute: Institute
)

data class LoginChoiceItem(
    val instituteId: String,
    val name: String,
    val instituteType: String = "School",
    val code: String,
    val academicYear: String = "",
    val role: String,
    val displayName: String
)

sealed class LoginOutcome {
    data class Authenticated(val auth: AuthResponse) : LoginOutcome()
    data class RequiresInstituteSelection(
        val selectionToken: String,
        val institutes: List<LoginChoiceItem>
    ) : LoginOutcome()
}

data class GoogleVerifiedProfile(
    val idToken: String,
    val refreshToken: String? = null,
    val email: String,
    val displayName: String,
    val autoAdvancedFromLogin: Boolean = false
)

sealed class GoogleLoginOutcome {
    data class Authenticated(val auth: AuthResponse) : GoogleLoginOutcome()
    data class RequiresInstituteSelection(
        val selectionToken: String,
        val institutes: List<LoginChoiceItem>
    ) : GoogleLoginOutcome()
    data class NeedsInstituteSetup(val profile: GoogleVerifiedProfile) : GoogleLoginOutcome()
}

data class ClassSection(
    val id: String,
    val instituteId: String = "",
    val name: String,
    val gradeLevel: String,
    val section: String,
    val classTeacherId: String = "",
    val room: String = "",
    val subjects: List<String> = emptyList(),
    val defaultFee: Double? = null,
    val academicYear: String = ""
)

data class SubjectRecord(
    val id: String,
    val instituteId: String = "",
    val code: String,
    val name: String,
    val gradeLevel: String = "",
    val department: String = "Academic Core",
    val description: String = "",
    val credits: Double = 3.0,
    val weeklyPeriods: Int = 4,
    val passingScore: Double = 60.0,
    val maxScore: Double = 100.0,
    val teacherIds: List<String> = emptyList(),
    val classIds: List<String> = emptyList(),
    val status: String = "active",
    val createdAt: String = ""
)

data class TeacherProfile(
    val id: String,
    val instituteId: String = "",
    val employeeNo: String = "",
    val fullName: String,
    val email: String = "",
    val phone: String = "",
    val department: String = "Academic Faculty",
    val subjects: List<String> = emptyList(),
    val baseSalary: Double = 50000.0,
    val allowances: Double = 0.0,
    val deductions: Double = 0.0,
    val status: String = "active"
)

data class StudentSectionHistoryEntry(
    val classId: String,
    val from: String = "",
    val to: String? = null
)

data class StudentRecord(
    val id: String,
    val instituteId: String = "",
    val admissionNo: String = "",
    val fullName: String,
    val classId: String,
    val section: String = "A",
    val rollNo: String = "01",
    val phone: String = "",
    val guardianRelation: String = "parent",
    val guardianName: String = "",
    val guardianEmail: String = "",
    val guardianPhone: String = "",
    val dob: String = "",
    val address: String = "",
    val bloodGroup: String = "Not Set",
    val monthlyFee: Double = 0.0,
    val photoUrl: String = "",
    val photoKey: String = "",
    val sectionHistory: List<StudentSectionHistoryEntry> = emptyList(),
    val status: String = "active"
)

fun generateNextNumericAdmissionNo(students: List<StudentRecord>, excludeStudentId: String? = null): String {
    val used = mutableSetOf<Int>()
    var maxSeq = 0
    var totalCount = 0
    for (stu in students) {
        if (excludeStudentId != null && stu.id == excludeStudentId) continue
        totalCount += 1
        val raw = stu.admissionNo.trim()
        if (raw.matches(Regex("^\\d+$"))) {
            val n = raw.toIntOrNull()
            if (n != null && n > 0) {
                used.add(n)
                if (n > maxSeq) maxSeq = n
            }
        }
    }
    var candidate = maxOf(maxSeq, totalCount) + 1
    while (used.contains(candidate)) {
        candidate += 1
    }
    return candidate.toString()
}

data class AttendanceRecord(
    val id: String,
    val instituteId: String = "",
    val studentId: String,
    val classId: String,
    val date: String,
    val status: String,
    val note: String? = null,
    val markedBy: String = "",
    val updatedAt: String = ""
)

data class GradeRecord(
    val id: String,
    val instituteId: String = "",
    val studentId: String,
    val classId: String,
    val subject: String,
    val assessmentName: String,
    val assessmentType: String = "test",
    val term: String = "Term 1",
    val score: Double,
    val maxScore: Double,
    val percentage: Double,
    val letterGrade: String,
    val gpaPoints: Double,
    val remarks: String? = null,
    val gradedAt: String = ""
)

data class ClassTestSubject(
    val subject: String,
    val maxScore: Double = 100.0
)

data class ClassTest(
    val id: String,
    val instituteId: String = "",
    val classId: String,
    val title: String,
    val assessmentType: String = "test",
    val term: String = "Term 3",
    val testDate: String = "",
    val subjects: List<ClassTestSubject> = emptyList(),
    val passingScore: Double = 60.0,
    val status: String = "scheduled",
    val notes: String? = null,
    val createdBy: String = "",
    val createdAt: String = "",
    val updatedAt: String = ""
)

data class AttendanceOnDemandResponse(
    val month: String,
    val date: String? = null,
    val attendance: List<AttendanceRecord> = emptyList(),
    val teacherAttendance: List<TeacherAttendanceRecord> = emptyList(),
    val leaveRequests: List<LeaveRequest> = emptyList(),
    val availableMonths: List<String> = emptyList(),
    val source: String = "r2-partitioned"
)

data class HomeworkAssignment(
    val id: String,
    val instituteId: String = "",
    val classId: String,
    val subject: String,
    val title: String,
    val description: String = "",
    val dueDate: String,
    val teacherName: String = ""
)

data class FeeInvoice(
    val id: String,
    val instituteId: String = "",
    val studentId: String,
    val classId: String? = null,
    val title: String,
    val term: String = "Term 1",
    val amountDue: Double,
    val amountPaid: Double,
    val dueDate: String,
    val status: String,
    val receiptNo: String? = null
)

data class PayrollRecord(
    val id: String,
    val instituteId: String = "",
    val teacherId: String,
    val month: String,
    val baseSalary: Double,
    val allowances: Double,
    val deductions: Double,
    val netPay: Double,
    val paymentStatus: String
)

data class TeacherAttendanceRecord(
    val id: String,
    val instituteId: String = "",
    val teacherId: String,
    val date: String,
    val status: String = "present",
    val checkInTime: String? = null,
    val note: String? = null,
    val markedBy: String? = null,
    val updatedAt: String? = null
)

data class CalendarEvent(
    val id: String,
    val instituteId: String = "",
    val title: String,
    val date: String,
    val category: String = "academic",
    val location: String? = null,
    val description: String = ""
)

data class Announcement(
    val id: String,
    val instituteId: String = "",
    val title: String,
    val body: String,
    val priority: String = "normal",
    val targetRole: String = "all",
    val authorName: String = "",
    val createdAt: String = ""
)

data class TimetableSlot(
    val id: String,
    val instituteId: String = "",
    val classId: String,
    val dayOfWeek: String,
    val periodNumber: Int,
    val startTime: String,
    val endTime: String,
    val subject: String,
    val teacherId: String = "",
    val room: String = ""
)

data class LeaveRequest(
    val id: String,
    val instituteId: String = "",
    val requesterRole: String = "student",
    val studentId: String? = null,
    val teacherId: String? = null,
    val applicantName: String,
    val category: String = "sick",
    val startDate: String,
    val endDate: String,
    val reason: String,
    val status: String = "pending",
    val reviewNote: String? = null,
    val createdAt: String = ""
)

data class CredentialStatusSummary(
    val userId: String = "",
    val phone: String? = null,
    val mustChangePassword: Boolean = true
)

data class InstituteBundle(
    val institute: Institute,
    val classes: List<ClassSection> = emptyList(),
    val subjects: List<SubjectRecord> = emptyList(),
    val teachers: List<TeacherProfile> = emptyList(),
    val students: List<StudentRecord> = emptyList(),
    val attendance: List<AttendanceRecord> = emptyList(),
    val grades: List<GradeRecord> = emptyList(),
    val classTests: List<ClassTest> = emptyList(),
    val homework: List<HomeworkAssignment> = emptyList(),
    val fees: List<FeeInvoice> = emptyList(),
    val payroll: List<PayrollRecord> = emptyList(),
    val teacherAttendance: List<TeacherAttendanceRecord> = emptyList(),
    val timetable: List<TimetableSlot> = emptyList(),
    val leaveRequests: List<LeaveRequest> = emptyList(),
    val calendarEvents: List<CalendarEvent> = emptyList(),
    val announcements: List<Announcement> = emptyList(),
    val credentialStatuses: Map<String, CredentialStatusSummary> = emptyMap(),
    val lastSyncedAt: String = "",
    val syncVersion: String = ""
)

data class PendingSyncMutation(
    val mutationId: String,
    val type: String,
    val payload: Map<String, Any?>,
    val queuedAt: String
)

data class PdfDesignSettings(
    val mode: String = "standard", // "standard" | "pro"
    val paletteId: String = "forest-gold",
    val primaryColor: String = "#1B4332",
    val secondaryColor: String = "#2D6A4F",
    val accentColor: String = "#D97706",
    val tintColor: String = "#F3EFE6",
    val headerTextColor: String = "#FAF8F4",
    val multiColorRibbon: Boolean = true,
    val showStudentPositions: Boolean = true,
    val highlightFailedRed: Boolean = true
) {
    val isPro: Boolean get() = mode == "pro"
    val effectiveShowPositions: Boolean get() = isPro && showStudentPositions
    val effectiveHighlightFailedRed: Boolean get() = isPro && highlightFailedRed
}

fun formatOrdinalPosition(rank: Int): String {
    if (rank <= 0) return "—"
    val mod100 = rank % 100
    if (mod100 in 11..13) return "${rank}th"
    return when (rank % 10) {
        1 -> "${rank}st"
        2 -> "${rank}nd"
        3 -> "${rank}rd"
        else -> "${rank}th"
    }
}

fun computeStudentPositionsByPct(
    percentagesByStudentId: Map<String, Double>
): Map<String, String> {
    val sorted = percentagesByStudentId.entries
        .map { it.key to (Math.round(it.value * 10.0) / 10.0) }
        .sortedByDescending { it.second }
    val out = mutableMapOf<String, String>()
    var currentRank = 0
    var lastPct: Double? = null
    sorted.forEachIndexed { idx, (id, pct) ->
        if (lastPct == null || pct != lastPct) {
            currentRank = idx + 1
            lastPct = pct
        }
        out[id] = formatOrdinalPosition(currentRank)
    }
    return out
}

