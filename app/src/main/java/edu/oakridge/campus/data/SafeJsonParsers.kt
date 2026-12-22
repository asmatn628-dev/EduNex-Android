package edu.oakridge.campus.data

import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import edu.oakridge.campus.model.*

internal object SafeJsonParsers {

    fun JsonObject.safeStr(key: String, default: String = ""): String {
        val el = get(key) ?: return default
        if (el.isJsonNull || !el.isJsonPrimitive) return default
        return runCatching { el.asString }.getOrDefault(default)
    }

    fun JsonObject.safeOptStr(key: String): String? {
        val el = get(key) ?: return null
        if (el.isJsonNull || !el.isJsonPrimitive) return null
        return runCatching { el.asString }.getOrNull()
    }

    fun JsonObject.safeDbl(key: String, default: Double = 0.0): Double {
        val el = get(key) ?: return default
        if (el.isJsonNull || !el.isJsonPrimitive) return default
        return runCatching {
            val p = el.asJsonPrimitive
            if (p.isNumber) p.asDouble else p.asString.toDoubleOrNull() ?: default
        }.getOrDefault(default)
    }

    fun JsonObject.safeOptDbl(key: String): Double? {
        val el = get(key) ?: return null
        if (el.isJsonNull || !el.isJsonPrimitive) return null
        return runCatching {
            val p = el.asJsonPrimitive
            if (p.isNumber) p.asDouble else p.asString.toDoubleOrNull()
        }.getOrNull()
    }

    fun JsonObject.safeInt(key: String, default: Int = 0): Int {
        val el = get(key) ?: return default
        if (el.isJsonNull || !el.isJsonPrimitive) return default
        return runCatching {
            val p = el.asJsonPrimitive
            if (p.isNumber) p.asInt else p.asString.toIntOrNull() ?: default
        }.getOrDefault(default)
    }

    fun JsonObject.safeBool(key: String, default: Boolean = false): Boolean {
        val el = get(key) ?: return default
        if (el.isJsonNull || !el.isJsonPrimitive) return default
        return runCatching {
            val p = el.asJsonPrimitive
            if (p.isBoolean) p.asBoolean else p.asString.toBooleanStrictOrNull() ?: default
        }.getOrDefault(default)
    }

    fun JsonObject.safeStrList(key: String): List<String> {
        val el = get(key) ?: return emptyList()
        if (!el.isJsonArray) return emptyList()
        return el.asJsonArray.mapNotNull { item ->
            if (item == null || item.isJsonNull || !item.isJsonPrimitive) null
            else runCatching { item.asString }.getOrNull()
        }
    }

    fun JsonObject.safeDblMap(key: String): Map<String, Double> {
        val el = get(key) ?: return emptyMap()
        if (!el.isJsonObject) return emptyMap()
        val out = LinkedHashMap<String, Double>()
        for ((k, v) in el.asJsonObject.entrySet()) {
            if (v != null && !v.isJsonNull && v.isJsonPrimitive) {
                val num = runCatching {
                    val p = v.asJsonPrimitive
                    if (p.isNumber) p.asDouble else p.asString.toDoubleOrNull()
                }.getOrNull()
                if (num != null) out[k] = num
            }
        }
        return out
    }

    inline fun <T> JsonObject.safeObjList(key: String, parser: (JsonObject) -> T): List<T> {
        val el = get(key) ?: return emptyList()
        if (!el.isJsonArray) return emptyList()
        return el.asJsonArray.mapNotNull { item ->
            if (item != null && item.isJsonObject) runCatching { parser(item.asJsonObject) }.getOrNull()
            else null
        }
    }

    fun parsePublicInstituteList(arr: JsonArray): List<PublicInstitute> =
        arr.mapNotNull { item ->
            if (item != null && item.isJsonObject) runCatching { parsePublicInstitute(item.asJsonObject) }.getOrNull()
            else null
        }

    fun parsePublicInstitute(o: JsonObject) = PublicInstitute(
        id = o.safeStr("id"),
        name = o.safeStr("name"),
        instituteType = o.safeStr("instituteType", "School").ifBlank { "School" },
        code = o.safeStr("code"),
        tagline = o.safeStr("tagline"),
        academicYear = o.safeStr("academicYear"),
        logoUrl = o.safeStr("logoUrl"),
        studentCount = o.safeInt("studentCount", 0)
    )

    fun parseInstitute(o: JsonObject) = Institute(
        id = o.safeStr("id"),
        name = o.safeStr("name"),
        instituteType = o.safeStr("instituteType", "School").ifBlank { "School" },
        code = o.safeStr("code"),
        tagline = o.safeStr("tagline"),
        address = o.safeStr("address"),
        phone = o.safeStr("phone"),
        email = o.safeStr("email"),
        academicYear = o.safeStr("academicYear"),
        logoUrl = o.safeStr("logoUrl"),
        classCatalog = o.safeStrList("classCatalog"),
        classDefaultFees = o.safeDblMap("classDefaultFees")
    )

    fun parseSessionUser(o: JsonObject) = SessionUser(
        id = o.safeStr("id"),
        instituteId = o.safeStr("instituteId"),
        displayName = o.safeStr("displayName"),
        email = o.safeStr("email"),
        phone = o.safeStr("phone"),
        title = o.safeStr("title"),
        role = o.safeStr("role"),
        linkedStudentIds = o.safeStrList("linkedStudentIds"),
        teacherId = o.safeOptStr("teacherId"),
        studentId = o.safeOptStr("studentId"),
        mustChangePassword = o.safeBool("mustChangePassword", false)
    )

    fun parseAuthResponse(o: JsonObject): AuthResponse? {
        val userObj = o.get("user")?.takeIf { it.isJsonObject }?.asJsonObject ?: return null
        val instObj = o.get("institute")?.takeIf { it.isJsonObject }?.asJsonObject ?: return null
        return AuthResponse(
            token = o.safeStr("token"),
            user = parseSessionUser(userObj),
            institute = parseInstitute(instObj)
        )
    }

    fun parseLoginChoiceList(arr: JsonArray): List<LoginChoiceItem> =
        arr.mapNotNull { item ->
            if (item != null && item.isJsonObject) {
                val o = item.asJsonObject
                LoginChoiceItem(
                    instituteId = o.safeStr("instituteId"),
                    name = o.safeStr("name"),
                    instituteType = o.safeStr("instituteType", "School").ifBlank { "School" },
                    code = o.safeStr("code"),
                    academicYear = o.safeStr("academicYear"),
                    role = o.safeStr("role"),
                    displayName = o.safeStr("displayName")
                )
            } else null
        }

    fun parseCredentialStatuses(el: JsonElement?): Map<String, CredentialStatusSummary> {
        if (el == null || !el.isJsonObject) return emptyMap()
        val out = LinkedHashMap<String, CredentialStatusSummary>()
        for ((k, v) in el.asJsonObject.entrySet()) {
            if (v != null && v.isJsonObject) {
                val o = v.asJsonObject
                out[k] = CredentialStatusSummary(
                    userId = o.safeStr("userId"),
                    phone = o.safeOptStr("phone"),
                    mustChangePassword = o.safeBool("mustChangePassword", true)
                )
            }
        }
        return out
    }

    fun parseClassSection(o: JsonObject) = ClassSection(
        id = o.safeStr("id"),
        instituteId = o.safeStr("instituteId"),
        name = o.safeStr("name"),
        gradeLevel = o.safeStr("gradeLevel"),
        section = o.safeStr("section"),
        classTeacherId = o.safeStr("classTeacherId"),
        room = o.safeStr("room"),
        subjects = o.safeStrList("subjects"),
        defaultFee = o.safeOptDbl("defaultFee"),
        academicYear = o.safeStr("academicYear")
    )

    fun parseSubject(o: JsonObject) = SubjectRecord(
        id = o.safeStr("id"),
        instituteId = o.safeStr("instituteId"),
        code = o.safeStr("code"),
        name = o.safeStr("name"),
        gradeLevel = o.safeStr("gradeLevel"),
        department = o.safeStr("department", "Academic Core"),
        description = o.safeStr("description"),
        credits = o.safeDbl("credits", 3.0),
        weeklyPeriods = o.safeInt("weeklyPeriods", 4),
        passingScore = o.safeDbl("passingScore", 60.0),
        maxScore = o.safeDbl("maxScore", 100.0),
        teacherIds = o.safeStrList("teacherIds"),
        classIds = o.safeStrList("classIds"),
        status = o.safeStr("status", "active"),
        createdAt = o.safeStr("createdAt")
    )

    fun parseTeacher(o: JsonObject) = TeacherProfile(
        id = o.safeStr("id"),
        instituteId = o.safeStr("instituteId"),
        employeeNo = o.safeStr("employeeNo"),
        fullName = o.safeStr("fullName"),
        email = o.safeStr("email"),
        phone = o.safeStr("phone"),
        department = o.safeStr("department", "Academic Faculty"),
        subjects = o.safeStrList("subjects"),
        baseSalary = o.safeDbl("baseSalary", 50000.0),
        allowances = o.safeDbl("allowances", 0.0),
        deductions = o.safeDbl("deductions", 0.0),
        status = o.safeStr("status", "active")
    )

    fun parseStudent(o: JsonObject) = StudentRecord(
        id = o.safeStr("id"),
        instituteId = o.safeStr("instituteId"),
        admissionNo = o.safeStr("admissionNo"),
        fullName = o.safeStr("fullName"),
        classId = o.safeStr("classId"),
        section = o.safeStr("section", "A").ifBlank { "A" },
        rollNo = o.safeStr("rollNo", "01").ifBlank { "01" },
        phone = o.safeStr("phone"),
        guardianRelation = o.safeStr("guardianRelation", "parent").ifBlank { "parent" },
        guardianName = o.safeStr("guardianName"),
        guardianEmail = o.safeStr("guardianEmail"),
        guardianPhone = o.safeStr("guardianPhone"),
        dob = o.safeStr("dob"),
        address = o.safeStr("address"),
        bloodGroup = o.safeStr("bloodGroup", "Not Set").ifBlank { "Not Set" },
        monthlyFee = o.safeDbl("monthlyFee", 0.0),
        photoUrl = o.safeStr("photoUrl"),
        photoKey = o.safeStr("photoKey"),
        sectionHistory = o.safeObjList("sectionHistory") { h ->
            StudentSectionHistoryEntry(
                classId = h.safeStr("classId"),
                from = h.safeStr("from"),
                to = h.safeOptStr("to")
            )
        },
        status = o.safeStr("status", "active").ifBlank { "active" }
    )

    fun parseAttendance(o: JsonObject) = AttendanceRecord(
        id = o.safeStr("id"),
        instituteId = o.safeStr("instituteId"),
        studentId = o.safeStr("studentId"),
        classId = o.safeStr("classId"),
        date = o.safeStr("date"),
        status = o.safeStr("status"),
        note = o.safeOptStr("note"),
        markedBy = o.safeStr("markedBy"),
        updatedAt = o.safeStr("updatedAt")
    )

    fun parseGrade(o: JsonObject) = GradeRecord(
        id = o.safeStr("id"),
        instituteId = o.safeStr("instituteId"),
        studentId = o.safeStr("studentId"),
        classId = o.safeStr("classId"),
        subject = o.safeStr("subject"),
        assessmentName = o.safeStr("assessmentName"),
        assessmentType = o.safeStr("assessmentType", "test"),
        term = o.safeStr("term", "Term 1"),
        score = o.safeDbl("score", 0.0),
        maxScore = o.safeDbl("maxScore", 100.0),
        percentage = o.safeDbl("percentage", 0.0),
        letterGrade = o.safeStr("letterGrade"),
        gpaPoints = o.safeDbl("gpaPoints", 0.0),
        remarks = o.safeOptStr("remarks"),
        gradedAt = o.safeStr("gradedAt")
    )

    fun parseClassTest(o: JsonObject) = ClassTest(
        id = o.safeStr("id"),
        instituteId = o.safeStr("instituteId"),
        classId = o.safeStr("classId"),
        title = o.safeStr("title"),
        assessmentType = o.safeStr("assessmentType", "test"),
        term = o.safeStr("term", "Term 3"),
        testDate = o.safeStr("testDate"),
        subjects = o.safeObjList("subjects") { s ->
            ClassTestSubject(
                subject = s.safeStr("subject"),
                maxScore = s.safeDbl("maxScore", 100.0)
            )
        },
        passingScore = o.safeDbl("passingScore", 60.0),
        status = o.safeStr("status", "scheduled"),
        notes = o.safeOptStr("notes"),
        createdBy = o.safeStr("createdBy"),
        createdAt = o.safeStr("createdAt"),
        updatedAt = o.safeStr("updatedAt")
    )

    fun parseHomework(o: JsonObject) = HomeworkAssignment(
        id = o.safeStr("id"),
        instituteId = o.safeStr("instituteId"),
        classId = o.safeStr("classId"),
        subject = o.safeStr("subject"),
        title = o.safeStr("title"),
        description = o.safeStr("description"),
        dueDate = o.safeStr("dueDate"),
        teacherName = o.safeStr("teacherName")
    )

    fun parseFeeInvoice(o: JsonObject) = FeeInvoice(
        id = o.safeStr("id"),
        instituteId = o.safeStr("instituteId"),
        studentId = o.safeStr("studentId"),
        classId = o.safeOptStr("classId"),
        title = o.safeStr("title"),
        term = o.safeStr("term", "Term 1"),
        amountDue = o.safeDbl("amountDue", 0.0),
        amountPaid = o.safeDbl("amountPaid", 0.0),
        dueDate = o.safeStr("dueDate"),
        status = o.safeStr("status"),
        receiptNo = o.safeOptStr("receiptNo")
    )

    fun parsePayroll(o: JsonObject) = PayrollRecord(
        id = o.safeStr("id"),
        instituteId = o.safeStr("instituteId"),
        teacherId = o.safeStr("teacherId"),
        month = o.safeStr("month"),
        baseSalary = o.safeDbl("baseSalary", 0.0),
        allowances = o.safeDbl("allowances", 0.0),
        deductions = o.safeDbl("deductions", 0.0),
        netPay = o.safeDbl("netPay", 0.0),
        paymentStatus = o.safeStr("paymentStatus")
    )

    fun parseTeacherAttendance(o: JsonObject) = TeacherAttendanceRecord(
        id = o.safeStr("id"),
        instituteId = o.safeStr("instituteId"),
        teacherId = o.safeStr("teacherId"),
        date = o.safeStr("date"),
        status = o.safeStr("status", "present"),
        checkInTime = o.safeOptStr("checkInTime"),
        note = o.safeOptStr("note"),
        markedBy = o.safeOptStr("markedBy"),
        updatedAt = o.safeOptStr("updatedAt")
    )

    fun parseCalendarEvent(o: JsonObject) = CalendarEvent(
        id = o.safeStr("id"),
        instituteId = o.safeStr("instituteId"),
        title = o.safeStr("title"),
        date = o.safeStr("date"),
        category = o.safeStr("category", "academic"),
        location = o.safeOptStr("location"),
        description = o.safeStr("description")
    )

    fun parseAnnouncement(o: JsonObject) = Announcement(
        id = o.safeStr("id"),
        instituteId = o.safeStr("instituteId"),
        title = o.safeStr("title"),
        body = o.safeStr("body"),
        priority = o.safeStr("priority", "normal"),
        targetRole = o.safeStr("targetRole", "all"),
        authorName = o.safeStr("authorName"),
        createdAt = o.safeStr("createdAt")
    )

    fun parseTimetableSlot(o: JsonObject) = TimetableSlot(
        id = o.safeStr("id"),
        instituteId = o.safeStr("instituteId"),
        classId = o.safeStr("classId"),
        dayOfWeek = o.safeStr("dayOfWeek"),
        periodNumber = o.safeInt("periodNumber", 0),
        startTime = o.safeStr("startTime"),
        endTime = o.safeStr("endTime"),
        subject = o.safeStr("subject"),
        teacherId = o.safeStr("teacherId"),
        room = o.safeStr("room")
    )

    fun parseLeaveRequest(o: JsonObject) = LeaveRequest(
        id = o.safeStr("id"),
        instituteId = o.safeStr("instituteId"),
        requesterRole = o.safeStr("requesterRole", "student"),
        studentId = o.safeOptStr("studentId"),
        teacherId = o.safeOptStr("teacherId"),
        applicantName = o.safeStr("applicantName"),
        category = o.safeStr("category", "sick"),
        startDate = o.safeStr("startDate"),
        endDate = o.safeStr("endDate"),
        reason = o.safeStr("reason"),
        status = o.safeStr("status", "pending"),
        reviewNote = o.safeOptStr("reviewNote"),
        createdAt = o.safeStr("createdAt")
    )
}
