package edu.oakridge.campus.data

import android.content.Context
import android.content.SharedPreferences
import com.google.gson.Gson
import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.google.gson.reflect.TypeToken
import edu.oakridge.campus.BuildConfig
import edu.oakridge.campus.model.Announcement
import edu.oakridge.campus.model.AttendanceRecord
import edu.oakridge.campus.model.AuthResponse
import edu.oakridge.campus.model.CalendarEvent
import edu.oakridge.campus.model.ClassSection
import edu.oakridge.campus.model.ClassTest
import edu.oakridge.campus.model.ClassTestSubject
import edu.oakridge.campus.model.FeeInvoice
import edu.oakridge.campus.model.FirebaseConfig
import edu.oakridge.campus.model.GoogleLoginOutcome
import edu.oakridge.campus.model.GoogleVerifiedProfile
import edu.oakridge.campus.model.GradeRecord
import edu.oakridge.campus.model.HomeworkAssignment
import edu.oakridge.campus.model.Institute
import edu.oakridge.campus.model.InstituteBundle
import edu.oakridge.campus.model.LeaveRequest
import edu.oakridge.campus.model.LoginChoiceItem
import edu.oakridge.campus.model.LoginOutcome
import edu.oakridge.campus.model.PayrollRecord
import edu.oakridge.campus.model.PendingSyncMutation
import edu.oakridge.campus.model.PublicInstitute
import edu.oakridge.campus.model.SessionUser
import edu.oakridge.campus.model.StudentRecord
import edu.oakridge.campus.model.StudentSectionHistoryEntry
import edu.oakridge.campus.model.SubjectRecord
import edu.oakridge.campus.model.TeacherAttendanceRecord
import edu.oakridge.campus.model.TeacherProfile
import edu.oakridge.campus.model.TimetableSlot
import edu.oakridge.campus.model.generateNextNumericAdmissionNo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.time.Instant
import java.time.LocalDate
import java.util.concurrent.TimeUnit
import kotlin.math.max
import kotlin.math.roundToInt

class UnauthorizedException(message: String) : Exception(message)

data class RollNoShift(
    val studentId: String,
    val previousRollNo: String,
    val nextRollNo: String,
    val numericRoll: Int,
    val delta: Int
)

fun parseRollNumber(raw: String?): Int? {
    val trimmed = raw?.trim().orEmpty()
    if (!trimmed.matches(Regex("^\\d+$"))) return null
    val num = trimmed.toIntOrNull() ?: return null
    return if (num >= 1) num else null
}

fun formatRollNumber(num: Int, minWidth: Int = 2): String {
    val safe = max(1, num)
    return safe.toString().padStart(max(2, minWidth), '0')
}

fun getNextSectionRollNo(
    students: List<StudentRecord>,
    classId: String,
    excludeStudentId: String? = null
): String {
    if (classId.isBlank()) return "01"
    val sectionStudents = students.filter { it.classId == classId }
    val others = if (excludeStudentId != null) {
        sectionStudents.filter { it.id != excludeStudentId }
    } else {
        sectionStudents
    }

    var maxOtherRoll = 0
    var maxWidth = 2
    for (stu in sectionStudents) {
        val parsed = parseRollNumber(stu.rollNo) ?: continue
        maxWidth = max(maxWidth, stu.rollNo.trim().length)
        if ((excludeStudentId == null || stu.id != excludeStudentId) && parsed > maxOtherRoll) {
            maxOtherRoll = parsed
        }
    }

    val nextNum = when {
        maxOtherRoll > 0 -> maxOtherRoll + 1
        others.isNotEmpty() -> others.size + 1
        else -> 1
    }
    return formatRollNumber(nextNum, maxWidth)
}

fun computeRollNoShifts(
    students: List<StudentRecord>,
    classId: String,
    targetRollNo: String,
    excludeStudentId: String? = null
): List<RollNoShift> {
    val targetNum = parseRollNumber(targetRollNo) ?: return emptyList()
    if (classId.isBlank()) return emptyList()

    val others = students.filter {
        it.classId == classId && (excludeStudentId == null || it.id != excludeStudentId)
    }
    val existing = excludeStudentId?.let { exId -> students.find { it.id == exId } }
    val oldSameSectionNum = if (existing != null && existing.classId == classId) {
        parseRollNumber(existing.rollNo)
    } else {
        null
    }

    if (oldSameSectionNum != null && oldSameSectionNum == targetNum) {
        return emptyList()
    }

    if (oldSameSectionNum != null && targetNum > oldSameSectionNum) {
        return others.mapNotNull { s ->
            val n = parseRollNumber(s.rollNo) ?: return@mapNotNull null
            if (n > oldSameSectionNum && n <= targetNum) {
                val width = max(2, s.rollNo.trim().length)
                RollNoShift(
                    studentId = s.id,
                    previousRollNo = s.rollNo.trim(),
                    nextRollNo = formatRollNumber(n - 1, width),
                    numericRoll = n,
                    delta = -1
                )
            } else {
                null
            }
        }.sortedBy { it.numericRoll }
    }

    val hasCollision = others.any { parseRollNumber(it.rollNo) == targetNum }
    if (!hasCollision) return emptyList()

    val upperBound = if (oldSameSectionNum != null && targetNum < oldSameSectionNum) {
        oldSameSectionNum
    } else {
        null
    }

    return others.mapNotNull { s ->
        val n = parseRollNumber(s.rollNo) ?: return@mapNotNull null
        val inRange = if (upperBound != null) {
            n in targetNum until upperBound
        } else {
            n >= targetNum
        }
        if (inRange) {
            val width = max(2, s.rollNo.trim().length)
            RollNoShift(
                studentId = s.id,
                previousRollNo = s.rollNo.trim(),
                nextRollNo = formatRollNumber(n + 1, width),
                numericRoll = n,
                delta = 1
            )
        } else {
            null
        }
    }.sortedBy { it.numericRoll }
}

private fun compareNatural(a: String, b: String): Int {
    val re = Regex("(\\d+|\\D+)")
    val tokensA = re.findAll(a.trim().lowercase()).map { it.value }.toList()
    val tokensB = re.findAll(b.trim().lowercase()).map { it.value }.toList()
    val count = minOf(tokensA.size, tokensB.size)
    for (i in 0 until count) {
        val ta = tokensA[i]
        val tb = tokensB[i]
        val na = ta.toLongOrNull()
        val nb = tb.toLongOrNull()
        val cmp = if (na != null && nb != null) na.compareTo(nb) else ta.compareTo(tb)
        if (cmp != 0) return cmp
    }
    return tokensA.size.compareTo(tokensB.size)
}

fun sortStudentsByRollNo(students: List<StudentRecord>): List<StudentRecord> {
    return students.sortedWith { a, b ->
        val na = parseRollNumber(a.rollNo)
        val nb = parseRollNumber(b.rollNo)
        when {
            na != null && nb != null && na != nb -> na.compareTo(nb)
            na != null && nb == null -> -1
            na == null && nb != null -> 1
            else -> {
                val rollCmp = compareNatural(a.rollNo, b.rollNo)
                if (rollCmp != 0) rollCmp else compareNatural(a.fullName, b.fullName)
            }
        }
    }
}

fun sortStudentsByClassAndRoll(
    students: List<StudentRecord>,
    classes: List<ClassSection>
): List<StudentRecord> {
    val classMap = classes.associateBy { it.id }
    return students.sortedWith { a, b ->
        val clsA = classMap[a.classId]
        val clsB = classMap[b.classId]
        val cmp = if (clsA != null && clsB != null) {
            val gA = clsA.gradeLevel.ifBlank { clsA.name }
            val gB = clsB.gradeLevel.ifBlank { clsB.name }
            val gCmp = compareNatural(gA, gB)
            if (gCmp != 0) gCmp else {
                val sCmp = compareNatural(clsA.section, clsB.section)
                if (sCmp != 0) sCmp else compareNatural(clsA.name, clsB.name)
            }
        } else {
            val labelA = clsA?.name ?: a.section
            val labelB = clsB?.name ?: b.section
            compareNatural(labelA, labelB)
        }
        if (cmp != 0) cmp else {
            val na = parseRollNumber(a.rollNo)
            val nb = parseRollNumber(b.rollNo)
            when {
                na != null && nb != null && na != nb -> na.compareTo(nb)
                na != null && nb == null -> -1
                na == null && nb != null -> 1
                else -> {
                    val rollCmp = compareNatural(a.rollNo, b.rollNo)
                    if (rollCmp != 0) rollCmp else compareNatural(a.fullName, b.fullName)
                }
            }
        }
    }
}

class CampusRepository(context: Context) {
    private val prefs: SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val gson = Gson()
    private val jsonMediaType = "application/json; charset=utf-8".toMediaType()
    private val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(45, TimeUnit.SECONDS)
        .writeTimeout(30, TimeUnit.SECONDS)
        .build()

    companion object {
        private const val PREFS_NAME = "edunex_campus_store_v1"
        private const val KEY_SESSION = "auth_session_v1"
        private const val KEY_API_BASE_URL = "api_base_url_v1"
        private const val KEY_SAVED_TAB = "saved_tab_v1"
        private const val KEY_PENDING_GOOGLE = "pending_google_setup_v1"
        private const val BUNDLE_PREFIX = "bundle_cache_v1_"
        private const val QUEUE_PREFIX = "sync_queue_v1_"
    }

    // ==================== LOCAL STORAGE & SESSION ====================

    fun getApiBaseUrl(): String {
        val stored = prefs.getString(KEY_API_BASE_URL, null)?.trim().orEmpty()
        val fallback = BuildConfig.API_BASE_URL.trim()
        return normalizeBaseUrl(stored.ifBlank { fallback })
    }

    fun setApiBaseUrl(url: String) {
        val cleaned = normalizeBaseUrl(url)
        prefs.edit().putString(KEY_API_BASE_URL, cleaned).apply()
    }

    private fun normalizeBaseUrl(raw: String): String {
        val trimmed = raw.trim().trimEnd('/')
        if (trimmed.isBlank()) return BuildConfig.API_BASE_URL.trim().trimEnd('/')
        return if (trimmed.startsWith("http://", ignoreCase = true) ||
            trimmed.startsWith("https://", ignoreCase = true)
        ) {
            trimmed
        } else {
            "https://$trimmed"
        }
    }

    fun loadSession(): AuthResponse? {
        val raw = prefs.getString(KEY_SESSION, null) ?: return null
        return runCatching {
            val parsed = gson.fromJson(raw, AuthResponse::class.java)
            if (parsed != null && parsed.token.isNotBlank() &&
                parsed.user.id.isNotBlank() && parsed.user.instituteId.isNotBlank()
            ) {
                parsed
            } else {
                null
            }
        }.getOrNull()
    }

    private fun saveSession(auth: AuthResponse) {
        prefs.edit().putString(KEY_SESSION, gson.toJson(auth)).apply()
    }

    fun clearSession() {
        prefs.edit().remove(KEY_SESSION).apply()
    }

    fun loadSavedTab(): Int = prefs.getInt(KEY_SAVED_TAB, 0).coerceAtLeast(0)

    fun saveTab(tab: Int) {
        prefs.edit().putInt(KEY_SAVED_TAB, tab.coerceAtLeast(0)).apply()
    }

    fun loadPendingGoogleSetup(): GoogleVerifiedProfile? {
        val raw = prefs.getString(KEY_PENDING_GOOGLE, null) ?: return null
        return runCatching {
            val parsed = gson.fromJson(raw, GoogleVerifiedProfile::class.java)
            if (parsed != null && parsed.idToken.isNotBlank() && parsed.email.isNotBlank()) parsed else null
        }.getOrNull()
    }

    fun savePendingGoogleSetup(profile: GoogleVerifiedProfile) {
        prefs.edit().putString(KEY_PENDING_GOOGLE, gson.toJson(profile)).apply()
    }

    fun clearPendingGoogleSetup() {
        prefs.edit().remove(KEY_PENDING_GOOGLE).apply()
    }

    private fun bundleKey(instituteId: String, userId: String) = "${BUNDLE_PREFIX}${instituteId}_$userId"
    private fun queueKey(instituteId: String, userId: String) = "${QUEUE_PREFIX}${instituteId}_$userId"

    fun loadCachedBundle(instituteId: String, userId: String): InstituteBundle? {
        val raw = prefs.getString(bundleKey(instituteId, userId), null) ?: return null
        return runCatching { parseBundle(raw) }.getOrNull()
    }

    private fun saveCachedBundle(instituteId: String, userId: String, bundle: InstituteBundle) {
        runCatching {
            prefs.edit().putString(bundleKey(instituteId, userId), gson.toJson(bundle)).apply()
        }
    }

    fun getPendingQueue(instituteId: String, userId: String): List<PendingSyncMutation> {
        val raw = prefs.getString(queueKey(instituteId, userId), null) ?: return emptyList()
        return runCatching {
            val type = object : TypeToken<List<PendingSyncMutation>>() {}.type
            gson.fromJson<List<PendingSyncMutation>>(raw, type) ?: emptyList()
        }.getOrDefault(emptyList())
    }

    fun getPendingCount(instituteId: String, userId: String): Int =
        getPendingQueue(instituteId, userId).size

    private fun savePendingQueue(
        instituteId: String,
        userId: String,
        queue: List<PendingSyncMutation>
    ) {
        val editor = prefs.edit()
        if (queue.isEmpty()) {
            editor.remove(queueKey(instituteId, userId))
        } else {
            editor.putString(queueKey(instituteId, userId), gson.toJson(queue))
        }
        editor.apply()
    }

    fun queueOnly(
        instituteId: String,
        userId: String,
        mutation: PendingSyncMutation,
        currentBundle: InstituteBundle,
        actorName: String
    ): Pair<InstituteBundle, Int> {
        val existing = getPendingQueue(instituteId, userId).toMutableList()
        existing.add(mutation)
        savePendingQueue(instituteId, userId, existing)
        val optimistic = applyOptimisticMutation(currentBundle, mutation, actorName)
        saveCachedBundle(instituteId, userId, optimistic)
        return optimistic to existing.size
    }

    // ==================== NETWORK API CALLS ====================

    suspend fun fetchPublicInstitutes(): List<PublicInstitute> = withContext(Dispatchers.IO) {
        val req = Request.Builder()
            .url("${getApiBaseUrl()}/api/auth/institutes")
            .get()
            .build()
        val bodyStr = executeRequest(req)
        val root = JsonParser.parseString(bodyStr).asJsonObject
        val arr = root.getAsJsonArray("institutes") ?: return@withContext emptyList()
        val type = object : TypeToken<List<PublicInstitute>>() {}.type
        gson.fromJson<List<PublicInstitute>>(arr, type) ?: emptyList()
    }

    suspend fun loginWithPassword(
        phone: String,
        password: String,
        role: String
    ): LoginOutcome = withContext(Dispatchers.IO) {
        val payload = JsonObject().apply {
            addProperty("identifier", phone.trim())
            addProperty("password", password)
            addProperty("role", role.trim())
        }
        val req = Request.Builder()
            .url("${getApiBaseUrl()}/api/auth/login")
            .post(payload.toString().toRequestBody(jsonMediaType))
            .build()
        val bodyStr = executeRequest(req)
        val root = JsonParser.parseString(bodyStr).asJsonObject
        if (root.get("requiresInstituteSelection")?.asBoolean == true) {
            val selectionToken = root.str("selectionToken")
            val arr = root.getAsJsonArray("institutes") ?: JsonArray()
            val choicesType = object : TypeToken<List<LoginChoiceItem>>() {}.type
            val choices = gson.fromJson<List<LoginChoiceItem>>(arr, choicesType) ?: emptyList()
            LoginOutcome.RequiresInstituteSelection(selectionToken, choices)
        } else {
            val auth = gson.fromJson(root, AuthResponse::class.java)
            saveSession(auth)
            LoginOutcome.Authenticated(auth)
        }
    }

    suspend fun selectInstitute(
        selectionToken: String,
        instituteId: String
    ): AuthResponse = withContext(Dispatchers.IO) {
        val payload = JsonObject().apply {
            addProperty("selectionToken", selectionToken.trim())
            addProperty("instituteId", instituteId.trim())
        }
        val req = Request.Builder()
            .url("${getApiBaseUrl()}/api/auth/select-institute")
            .post(payload.toString().toRequestBody(jsonMediaType))
            .build()
        val bodyStr = executeRequest(req)
        val auth = gson.fromJson(bodyStr, AuthResponse::class.java)
        saveSession(auth)
        auth
    }

    suspend fun exchangeGoogleIdTokenForFirebase(
        googleIdToken: String
    ): GoogleVerifiedProfile = withContext(Dispatchers.IO) {
        val payload = JsonObject().apply {
            addProperty("postBody", "id_token=${googleIdToken.trim()}&providerId=google.com")
            addProperty("requestUri", "https://${FirebaseConfig.AUTH_DOMAIN}")
            addProperty("returnIdpCredential", true)
            addProperty("returnSecureToken", true)
        }
        val req = Request.Builder()
            .url("https://identitytoolkit.googleapis.com/v1/accounts:signInWithIdp?key=${FirebaseConfig.API_KEY}")
            .post(payload.toString().toRequestBody(jsonMediaType))
            .build()
        val bodyStr = executeRequest(req)
        val root = JsonParser.parseString(bodyStr).asJsonObject
        val idToken = root.str("idToken")
        val email = root.str("email").lowercase()
        if (idToken.isBlank() || email.isBlank()) {
            throw IOException("Google sign-in did not return a valid Firebase account.")
        }
        GoogleVerifiedProfile(
            idToken = idToken,
            refreshToken = root.str("refreshToken").takeIf { it.isNotBlank() },
            email = email,
            displayName = root.str("displayName").ifBlank { email.substringBefore("@") }
        )
    }

    suspend fun refreshFirebaseIdToken(refreshToken: String): String = withContext(Dispatchers.IO) {
        val payload = JsonObject().apply {
            addProperty("grant_type", "refresh_token")
            addProperty("refresh_token", refreshToken.trim())
        }
        val req = Request.Builder()
            .url("https://securetoken.googleapis.com/v1/token?key=${FirebaseConfig.API_KEY}")
            .post(payload.toString().toRequestBody(jsonMediaType))
            .build()
        val bodyStr = executeRequest(req)
        val root = JsonParser.parseString(bodyStr).asJsonObject
        val refreshed = root.str("id_token")
        if (refreshed.isBlank()) {
            throw UnauthorizedException("Google session expired. Please sign in again.")
        }
        refreshed
    }

    suspend fun loginWithFirebaseGoogle(
        profile: GoogleVerifiedProfile,
        autoAdvanceOnUnmatched: Boolean
    ): GoogleLoginOutcome = withContext(Dispatchers.IO) {
        val activeProfile = try {
            attemptFirebaseGoogleLogin(profile)
        } catch (err: UnauthorizedException) {
            val refreshTok = profile.refreshToken
            if (!refreshTok.isNullOrBlank()) {
                val freshIdToken = refreshFirebaseIdToken(refreshTok)
                val updated = profile.copy(idToken = freshIdToken)
                savePendingGoogleSetup(updated)
                return@withContext resolveFirebaseGoogleResponse(
                    attemptFirebaseGoogleLogin(updated),
                    updated,
                    autoAdvanceOnUnmatched
                )
            }
            throw err
        }
        resolveFirebaseGoogleResponse(activeProfile, profile, autoAdvanceOnUnmatched)
    }

    private fun attemptFirebaseGoogleLogin(profile: GoogleVerifiedProfile): JsonObject {
        val payload = JsonObject().apply {
            addProperty("idToken", profile.idToken)
        }
        val req = Request.Builder()
            .url("${getApiBaseUrl()}/api/auth/firebase-google")
            .post(payload.toString().toRequestBody(jsonMediaType))
            .build()
        val bodyStr = executeRequest(req)
        return JsonParser.parseString(bodyStr).asJsonObject
    }

    private fun resolveFirebaseGoogleResponse(
        root: JsonObject,
        profile: GoogleVerifiedProfile,
        autoAdvanceOnUnmatched: Boolean
    ): GoogleLoginOutcome {
        val matched = root.get("matched")?.asBoolean == true
        if (matched && root.get("requiresInstituteSelection")?.asBoolean == true) {
            val selectionToken = root.str("selectionToken")
            val arr = root.getAsJsonArray("institutes") ?: JsonArray()
            val choicesType = object : TypeToken<List<LoginChoiceItem>>() {}.type
            val choices = gson.fromJson<List<LoginChoiceItem>>(arr, choicesType) ?: emptyList()
            clearPendingGoogleSetup()
            return GoogleLoginOutcome.RequiresInstituteSelection(selectionToken, choices)
        }
        if (matched) {
            val auth = gson.fromJson(root, AuthResponse::class.java)
            saveSession(auth)
            clearPendingGoogleSetup()
            return GoogleLoginOutcome.Authenticated(auth)
        }
        val gp = root.getAsJsonObject("googleProfile")
        val enrichedProfile = profile.copy(
            email = gp?.str("email")?.ifBlank { profile.email } ?: profile.email,
            displayName = gp?.str("displayName")?.ifBlank { profile.displayName } ?: profile.displayName,
            autoAdvancedFromLogin = autoAdvanceOnUnmatched
        )
        if (autoAdvanceOnUnmatched) {
            savePendingGoogleSetup(enrichedProfile)
        }
        return GoogleLoginOutcome.NeedsInstituteSetup(enrichedProfile)
    }

    suspend fun registerInstitute(
        instituteName: String,
        instituteType: String,
        instituteCode: String,
        adminName: String,
        adminTitle: String,
        phone: String,
        email: String,
        password: String,
        firebaseIdToken: String? = null
    ): AuthResponse = withContext(Dispatchers.IO) {
        val payload = JsonObject().apply {
            addProperty("instituteName", instituteName.trim())
            addProperty("instituteType", instituteType.trim())
            if (instituteCode.isNotBlank()) addProperty("instituteCode", instituteCode.trim())
            addProperty("adminName", adminName.trim())
            addProperty("adminTitle", adminTitle.trim())
            addProperty("phone", phone.trim())
            addProperty("email", email.trim().lowercase())
            addProperty("password", password)
            if (!firebaseIdToken.isNullOrBlank()) {
                addProperty("firebaseIdToken", firebaseIdToken.trim())
            }
        }
        val req = Request.Builder()
            .url("${getApiBaseUrl()}/api/auth/register-institute")
            .post(payload.toString().toRequestBody(jsonMediaType))
            .build()
        val bodyStr = executeRequest(req)
        val auth = gson.fromJson(bodyStr, AuthResponse::class.java)
        saveSession(auth)
        clearPendingGoogleSetup()
        auth
    }

    suspend fun refreshSessionMe(token: String): AuthResponse? = withContext(Dispatchers.IO) {
        val req = Request.Builder()
            .url("${getApiBaseUrl()}/api/auth/me")
            .header("Authorization", "Bearer $token")
            .get()
            .build()
        val bodyStr = executeRequest(req)
        val root = JsonParser.parseString(bodyStr).asJsonObject
        val userEl = root.get("user") ?: return@withContext null
        val user = gson.fromJson(userEl, SessionUser::class.java)
        val current = loadSession()
        val institute = root.get("institute")?.takeIf { !it.isJsonNull }?.let {
            gson.fromJson(it, Institute::class.java)
        } ?: current?.institute ?: return@withContext null
        val refreshedToken = root.str("token").ifBlank { token }
        val updated = AuthResponse(token = refreshedToken, user = user, institute = institute)
        saveSession(updated)
        updated
    }

    suspend fun changePassword(
        token: String,
        newPassword: String,
        currentPassword: String
    ): SessionUser = withContext(Dispatchers.IO) {
        val payload = JsonObject().apply {
            addProperty("newPassword", newPassword.trim())
            if (currentPassword.isNotBlank()) {
                addProperty("currentPassword", currentPassword)
            }
        }
        val req = Request.Builder()
            .url("${getApiBaseUrl()}/api/auth/change-password")
            .header("Authorization", "Bearer $token")
            .post(payload.toString().toRequestBody(jsonMediaType))
            .build()
        val bodyStr = executeRequest(req)
        val root = JsonParser.parseString(bodyStr).asJsonObject
        val updatedUser = gson.fromJson(root.get("user"), SessionUser::class.java)
        loadSession()?.let { current ->
            saveSession(current.copy(user = updatedUser))
        }
        updatedUser
    }

    suspend fun logout(token: String) = withContext(Dispatchers.IO) {
        runCatching {
            val req = Request.Builder()
                .url("${getApiBaseUrl()}/api/auth/logout")
                .header("Authorization", "Bearer $token")
                .post("{}".toRequestBody(jsonMediaType))
                .build()
            client.newCall(req).execute().close()
        }
        clearSession()
    }

    suspend fun fetchBundle(
        token: String,
        instituteId: String,
        userId: String
    ): InstituteBundle = withContext(Dispatchers.IO) {
        val req = Request.Builder()
            .url("${getApiBaseUrl()}/api/institute/bundle")
            .header("Authorization", "Bearer $token")
            .get()
            .build()
        val bodyStr = executeRequest(req)
        val fetched = parseBundle(bodyStr)
        val queue = getPendingQueue(instituteId, userId)
        val actorName = loadSession()?.user?.displayName ?: "Staff"
        val merged = queue.fold(fetched) { acc, mut ->
            runCatching { applyOptimisticMutation(acc, mut, actorName) }.getOrDefault(acc)
        }
        saveCachedBundle(instituteId, userId, merged)
        merged
    }

    suspend fun flushPending(
        token: String,
        instituteId: String,
        userId: String
    ): Pair<InstituteBundle?, Int> = withContext(Dispatchers.IO) {
        val queue = getPendingQueue(instituteId, userId)
        if (queue.isEmpty()) {
            val fresh = fetchBundle(token, instituteId, userId)
            return@withContext fresh to 0
        }

        val batch = queue.take(100)
        val bodyObj = JsonObject().apply {
            add("mutations", gson.toJsonTree(batch))
        }
        val req = Request.Builder()
            .url("${getApiBaseUrl()}/api/institute/sync")
            .header("Authorization", "Bearer $token")
            .post(bodyObj.toString().toRequestBody(jsonMediaType))
            .build()
        val bodyStr = executeRequest(req)
        val root = JsonParser.parseString(bodyStr).asJsonObject
        val ackedIds = root.getAsJsonArray("ackedIds")
            ?.mapNotNull { it.takeIf { el -> el.isJsonPrimitive }?.asString }
            ?.toSet()
            ?: emptySet()

        val remaining = queue.filterNot { it.mutationId in ackedIds }
        savePendingQueue(instituteId, userId, remaining)

        val serverBundle = root.get("bundle")?.takeIf { !it.isJsonNull }?.let {
            parseBundle(it.toString())
        } ?: if (remaining.isEmpty()) {
            runCatching { fetchBundle(token, instituteId, userId) }.getOrNull()
        } else {
            null
        }

        if (serverBundle != null) {
            val actorName = loadSession()?.user?.displayName ?: "Staff"
            val reapplied = remaining.fold(serverBundle) { acc, mut ->
                runCatching { applyOptimisticMutation(acc, mut, actorName) }.getOrDefault(acc)
            }
            saveCachedBundle(instituteId, userId, reapplied)
            reapplied to remaining.size
        } else {
            null to remaining.size
        }
    }

    // ==================== HTTP & JSON HELPERS ====================

    private fun executeRequest(request: Request): String {
        client.newCall(request).execute().use { response ->
            val bodyStr = response.body?.string().orEmpty()
            if (response.isSuccessful) {
                return bodyStr
            }
            val errMsg = runCatching {
                val json = JsonParser.parseString(bodyStr).asJsonObject
                json.get("error")?.takeIf { !it.isJsonNull }?.asString
                    ?: json.getAsJsonObject("error")?.str("message")
            }.getOrNull()?.takeIf { it.isNotBlank() }
                ?: "Request failed (${response.code})"

            if (response.code == 401) {
                throw UnauthorizedException(errMsg)
            }
            throw IOException(errMsg)
        }
    }

    private fun <T> JsonObject.optList(key: String, itemClass: Class<T>): List<T> {
        val el = get(key) ?: return emptyList()
        if (!el.isJsonArray) return emptyList()
        val type = TypeToken.getParameterized(List::class.java, itemClass).type
        return runCatching { gson.fromJson<List<T>>(el, type) }.getOrNull().orEmpty()
    }

    private fun parseBundle(jsonStr: String): InstituteBundle {
        val root = JsonParser.parseString(jsonStr).asJsonObject
        val instObj = root.getAsJsonObject("institute")
            ?: throw IOException("Server response is missing institute metadata.")
        val safeCatalog = instObj.optList("classCatalog", String::class.java)
        val safeDefaultFees = runCatching {
            val el = instObj.get("classDefaultFees")
            if (el != null && el.isJsonObject) {
                val type = object : TypeToken<Map<String, Double>>() {}.type
                gson.fromJson<Map<String, Double>>(el, type).orEmpty()
            } else emptyMap()
        }.getOrDefault(emptyMap())
        val safeCredStatuses = runCatching {
            val el = root.get("credentialStatuses")
            if (el != null && el.isJsonObject) {
                val type = object : TypeToken<Map<String, edu.oakridge.campus.model.CredentialStatusSummary>>() {}.type
                gson.fromJson<Map<String, edu.oakridge.campus.model.CredentialStatusSummary>>(el, type).orEmpty()
            } else emptyMap()
        }.getOrDefault(emptyMap())

        return InstituteBundle(
            institute = Institute(
                id = instObj.str("id"),
                name = instObj.str("name"),
                instituteType = instObj.str("instituteType").ifBlank { "School" },
                code = instObj.str("code"),
                tagline = instObj.str("tagline"),
                address = instObj.str("address"),
                phone = instObj.str("phone"),
                email = instObj.str("email"),
                academicYear = instObj.str("academicYear"),
                logoUrl = instObj.str("logoUrl"),
                classCatalog = safeCatalog,
                classDefaultFees = safeDefaultFees
            ),
            classes = root.optList("classes", ClassSection::class.java),
            subjects = root.optList("subjects", SubjectRecord::class.java),
            teachers = root.optList("teachers", TeacherProfile::class.java),
            students = root.optList("students", StudentRecord::class.java),
            attendance = root.optList("attendance", AttendanceRecord::class.java),
            grades = root.optList("grades", GradeRecord::class.java),
            classTests = root.optList("classTests", ClassTest::class.java),
            homework = root.optList("homework", HomeworkAssignment::class.java),
            fees = root.optList("fees", FeeInvoice::class.java),
            payroll = root.optList("payroll", PayrollRecord::class.java),
            teacherAttendance = root.optList("teacherAttendance", TeacherAttendanceRecord::class.java),
            timetable = root.optList("timetable", TimetableSlot::class.java),
            leaveRequests = root.optList("leaveRequests", LeaveRequest::class.java),
            calendarEvents = root.optList("calendarEvents", CalendarEvent::class.java),
            announcements = root.optList("announcements", Announcement::class.java),
            credentialStatuses = safeCredStatuses,
            lastSyncedAt = root.str("lastSyncedAt"),
            syncVersion = root.str("syncVersion")
        )
    }

    private fun JsonObject.str(key: String): String {
        val el = get(key) ?: return ""
        return if (el.isJsonNull) "" else el.asString
    }

    // ==================== OPTIMISTIC MUTATION REDUCER ====================

    private fun applyOptimisticMutation(
        bundle: InstituteBundle,
        mutation: PendingSyncMutation,
        actorName: String
    ): InstituteBundle {
        val p = mutation.payload
        val nowIso = Instant.now().toString()
        val todayIso = LocalDate.now().toString()

        fun str(key: String, fallback: String = ""): String {
            val v = p[key] ?: return fallback
            return v.toString().trim()
        }

        fun optStr(key: String): String? {
            val v = p[key] ?: return null
            return v.toString().trim().takeIf { it.isNotBlank() }
        }

        fun dbl(key: String, fallback: Double = 0.0): Double {
            val v = p[key] ?: return fallback
            return when (v) {
                is Number -> v.toDouble()
                else -> v.toString().trim().toDoubleOrNull() ?: fallback
            }.let { if (it.isFinite()) it else fallback }
        }

        fun intVal(key: String, fallback: Int = 0): Int = dbl(key, fallback.toDouble()).roundToInt()

        fun strList(key: String): List<String>? {
            val raw = p[key] ?: return null
            return when (raw) {
                is Iterable<*> -> raw.mapNotNull { it?.toString()?.trim()?.takeIf(String::isNotEmpty) }
                is JsonArray -> raw.mapNotNull { el: JsonElement ->
                    if (el.isJsonNull) null else el.asString.trim().takeIf(String::isNotEmpty)
                }
                else -> null
            }
        }

        fun normalizeCatalog(items: List<String>): List<String> {
            val seen = mutableSetOf<String>()
            val out = mutableListOf<String>()
            for (raw in items) {
                val label = raw.trim().take(40)
                if (label.isBlank()) continue
                val key = label.lowercase()
                if (seen.add(key)) out.add(label)
                if (out.size >= 80) break
            }
            return out
        }

        fun computeGrade(score: Double, maxScore: Double): Triple<Double, String, Double> {
            val safeMax = if (maxScore > 0.0) maxScore else 100.0
            val clamped = score.coerceIn(0.0, safeMax)
            val pct = Math.round((clamped / safeMax) * 1000.0) / 10.0
            val (letter, gpa) = when {
                pct >= 93 -> "A" to 4.0
                pct >= 90 -> "A-" to 3.7
                pct >= 87 -> "B+" to 3.3
                pct >= 83 -> "B" to 3.0
                pct >= 80 -> "B-" to 2.7
                pct >= 77 -> "C+" to 2.3
                pct >= 73 -> "C" to 2.0
                pct >= 70 -> "C-" to 1.7
                pct >= 65 -> "D+" to 1.3
                pct >= 60 -> "D" to 1.0
                else -> "F" to 0.0
            }
            return Triple(pct, letter, gpa)
        }

        return when (mutation.type) {
            "UPSERT_ATTENDANCE" -> {
                val stuId = str("studentId")
                val date = str("date", todayIso)
                if (stuId.isBlank()) return bundle
                val item = AttendanceRecord(
                    id = str("id", "att-$stuId-$date"),
                    instituteId = bundle.institute.id,
                    studentId = stuId,
                    classId = str("classId"),
                    date = date,
                    status = str("status", "present"),
                    note = optStr("note"),
                    markedBy = str("markedBy", actorName),
                    updatedAt = nowIso
                )
                val next = bundle.attendance.toMutableList()
                val idx = next.indexOfFirst { it.studentId == stuId && it.date == date }
                if (idx >= 0) next[idx] = item else next.add(item)
                bundle.copy(attendance = next)
            }

            "UPSERT_TEACHER_ATTENDANCE" -> {
                val teacherId = str("teacherId")
                val date = str("date", todayIso)
                if (teacherId.isBlank()) return bundle
                val next = bundle.teacherAttendance.toMutableList()
                val idx = next.indexOfFirst { it.teacherId == teacherId && it.date == date }
                val prev = if (idx >= 0) next[idx] else null
                val item = TeacherAttendanceRecord(
                    id = prev?.id ?: str("id", "tatt-$teacherId-$date"),
                    instituteId = bundle.institute.id,
                    teacherId = teacherId,
                    date = date,
                    status = str("status", prev?.status ?: "present"),
                    checkInTime = optStr("checkInTime") ?: prev?.checkInTime,
                    note = optStr("note") ?: prev?.note,
                    markedBy = str("markedBy", actorName),
                    updatedAt = nowIso
                )
                if (idx >= 0) next[idx] = item else next.add(0, item)
                bundle.copy(teacherAttendance = next)
            }

            "UPSERT_GRADE" -> {
                val score = dbl("score", 0.0)
                val maxScore = max(1.0, dbl("maxScore", 100.0))
                val (pct, letter, gpa) = computeGrade(score, maxScore)
                val id = str("id", "grd-${System.currentTimeMillis()}")
                val item = GradeRecord(
                    id = id,
                    instituteId = bundle.institute.id,
                    studentId = str("studentId"),
                    classId = str("classId"),
                    subject = str("subject"),
                    assessmentName = str("assessmentName"),
                    assessmentType = str("assessmentType", "test"),
                    term = str("term", "Term 3"),
                    score = score,
                    maxScore = maxScore,
                    percentage = pct,
                    letterGrade = letter,
                    gpaPoints = gpa,
                    remarks = optStr("remarks"),
                    gradedAt = str("gradedAt", todayIso)
                )
                val next = bundle.grades.toMutableList()
                val idx = next.indexOfFirst { it.id == id }
                if (idx >= 0) next[idx] = item else next.add(0, item)
                bundle.copy(grades = next)
            }

            "UPSERT_BATCH_GRADES" -> {
                val rawEntries = p["entries"] as? Iterable<*> ?: return bundle
                val next = bundle.grades.toMutableList()
                val conductedPairs = mutableSetOf<String>()
                var counter = 0
                for (raw in rawEntries) {
                    val map = raw as? Map<*, *> ?: continue
                    val stuId = map["studentId"]?.toString()?.trim().orEmpty()
                    val subject = map["subject"]?.toString()?.trim().orEmpty()
                    val assessment = map["assessmentName"]?.toString()?.trim().orEmpty()
                    if (stuId.isBlank() || subject.isBlank() || assessment.isBlank()) continue
                    val classId = map["classId"]?.toString()?.trim().orEmpty()
                    val score = (map["score"] as? Number)?.toDouble()
                        ?: map["score"]?.toString()?.toDoubleOrNull() ?: 0.0
                    val maxScore = max(
                        1.0,
                        (map["maxScore"] as? Number)?.toDouble()
                            ?: map["maxScore"]?.toString()?.toDoubleOrNull() ?: 100.0
                    )
                    val (pct, letter, gpa) = computeGrade(score, maxScore)
                    counter += 1
                    val id = map["id"]?.toString()?.trim()?.takeIf { it.isNotBlank() }
                        ?: "grd-$stuId-${System.currentTimeMillis()}-$counter"
                    val item = GradeRecord(
                        id = id,
                        instituteId = bundle.institute.id,
                        studentId = stuId,
                        classId = classId,
                        subject = subject,
                        assessmentName = assessment,
                        assessmentType = map["assessmentType"]?.toString()?.trim().orEmpty().ifBlank { "test" },
                        term = map["term"]?.toString()?.trim().orEmpty().ifBlank { "Term 3" },
                        score = score,
                        maxScore = maxScore,
                        percentage = pct,
                        letterGrade = letter,
                        gpaPoints = gpa,
                        remarks = map["remarks"]?.toString()?.trim()?.takeIf { it.isNotBlank() },
                        gradedAt = map["gradedAt"]?.toString()?.trim().orEmpty().ifBlank { todayIso }
                    )
                    val idx = next.indexOfFirst { it.id == id }
                    if (idx >= 0) next[idx] = item else next.add(0, item)
                    if (classId.isNotBlank()) {
                        conductedPairs.add("$classId::${assessment.lowercase()}")
                    }
                }
                val nextTests = if (conductedPairs.isNotEmpty()) {
                    bundle.classTests.map { t ->
                        if ("${t.classId}::${t.title.trim().lowercase()}" in conductedPairs) {
                            t.copy(status = "conducted", updatedAt = nowIso)
                        } else {
                            t
                        }
                    }
                } else {
                    bundle.classTests
                }
                bundle.copy(grades = next, classTests = nextTests)
            }

            "DELETE_GRADE" -> {
                val id = str("id")
                bundle.copy(grades = bundle.grades.filterNot { it.id == id })
            }

            "UPSERT_CLASS_TEST" -> {
                val classId = str("classId")
                val title = str("title")
                if (classId.isBlank() || title.isBlank()) return bundle
                val id = str("id", "tst-${System.currentTimeMillis()}")
                val existing = bundle.classTests.find { it.id == id }
                val rawSubjects = p["subjects"] as? Iterable<*>
                val cleanSubjects = rawSubjects?.mapNotNull { entry ->
                    val m = entry as? Map<*, *> ?: return@mapNotNull null
                    val subName = m["subject"]?.toString()?.trim().orEmpty()
                    if (subName.isBlank()) return@mapNotNull null
                    val maxScore = ((m["maxScore"] as? Number)?.toDouble()
                        ?: m["maxScore"]?.toString()?.toDoubleOrNull() ?: 100.0).coerceIn(1.0, 1000.0)
                    ClassTestSubject(subject = subName.take(80), maxScore = maxScore)
                }?.take(30) ?: existing?.subjects ?: emptyList()
                if (cleanSubjects.isEmpty()) return bundle
                val item = ClassTest(
                    id = id,
                    instituteId = bundle.institute.id,
                    classId = classId,
                    title = title.take(120),
                    assessmentType = str("assessmentType", existing?.assessmentType ?: "test"),
                    term = str("term", existing?.term ?: "Term 3").take(40),
                    testDate = str("testDate", existing?.testDate ?: todayIso).take(16),
                    subjects = cleanSubjects,
                    passingScore = dbl("passingScore", existing?.passingScore ?: 60.0).coerceIn(1.0, 100.0),
                    status = if (str("status") == "conducted") "conducted" else "scheduled",
                    notes = if (p.containsKey("notes")) optStr("notes") else existing?.notes,
                    createdBy = str("createdBy", existing?.createdBy ?: actorName),
                    createdAt = existing?.createdAt ?: str("createdAt", nowIso),
                    updatedAt = nowIso
                )
                val next = bundle.classTests.toMutableList()
                val idx = next.indexOfFirst { it.id == id }
                if (idx >= 0) next[idx] = item else next.add(0, item)
                bundle.copy(classTests = next)
            }

            "DELETE_CLASS_TEST" -> {
                val id = str("id")
                val existing = bundle.classTests.find { it.id == id }
                val nextTests = bundle.classTests.filterNot { it.id == id }
                val deleteGrades = p["deleteGrades"] == true
                val targetClassId = str("classId", existing?.classId.orEmpty())
                val targetTitle = str("title", existing?.title.orEmpty()).lowercase()
                val nextGrades = if (deleteGrades && targetClassId.isNotBlank() && targetTitle.isNotBlank()) {
                    bundle.grades.filterNot {
                        it.classId == targetClassId && it.assessmentName.trim().lowercase() == targetTitle
                    }
                } else {
                    bundle.grades
                }
                bundle.copy(classTests = nextTests, grades = nextGrades)
            }

            "UPSERT_HOMEWORK" -> {
                val id = str("id", "hw-${System.currentTimeMillis()}")
                val item = HomeworkAssignment(
                    id = id,
                    instituteId = bundle.institute.id,
                    classId = str("classId"),
                    subject = str("subject"),
                    title = str("title"),
                    description = str("description"),
                    dueDate = str("dueDate", todayIso),
                    teacherName = str("teacherName", actorName)
                )
                val next = bundle.homework.toMutableList()
                val idx = next.indexOfFirst { it.id == id }
                if (idx >= 0) next[idx] = item else next.add(0, item)
                bundle.copy(homework = next)
            }

            "UPSERT_FEE" -> {
                val id = str("id", "fee-${System.currentTimeMillis()}")
                val stuId = str("studentId")
                val matchedStu = bundle.students.find { it.id == stuId }
                val amountDue = max(0.0, dbl("amountDue", 0.0))
                val amountPaid = max(0.0, dbl("amountPaid", 0.0))
                val status = str("status").ifBlank {
                    when {
                        amountDue > 0 && amountPaid >= amountDue -> "paid"
                        amountPaid > 0 -> "partial"
                        else -> "unpaid"
                    }
                }
                val item = FeeInvoice(
                    id = id,
                    instituteId = bundle.institute.id,
                    studentId = stuId,
                    classId = optStr("classId") ?: matchedStu?.classId,
                    title = str("title", "Monthly Tuition Fee"),
                    term = str("term", "Term 1"),
                    amountDue = amountDue,
                    amountPaid = amountPaid,
                    dueDate = str("dueDate", todayIso),
                    status = status,
                    receiptNo = optStr("receiptNo")
                )
                val next = bundle.fees.toMutableList()
                val idx = next.indexOfFirst { it.id == id }
                if (idx >= 0) next[idx] = item else next.add(0, item)
                bundle.copy(fees = next)
            }

            "RECORD_FEE_PAYMENT" -> {
                val invoiceId = str("invoiceId")
                val paymentAmount = max(0.0, dbl("paymentAmount", 0.0))
                val nextFees = bundle.fees.map { f ->
                    if (f.id != invoiceId) f else {
                        val paid = minOf(f.amountDue, f.amountPaid + paymentAmount)
                        f.copy(
                            amountPaid = paid,
                            status = if (paid >= f.amountDue) "paid" else "partial",
                            receiptNo = f.receiptNo ?: "RCP-${System.currentTimeMillis().toString().takeLast(5)}"
                        )
                    }
                }
                bundle.copy(fees = nextFees)
            }

            "UPSERT_PAYROLL" -> {
                val teacherId = str("teacherId")
                val month = str("month", todayIso.take(7))
                val id = str("id", "pay-$teacherId-$month")
                val baseSalary = dbl("baseSalary", 50000.0)
                val allowances = dbl("allowances", 0.0)
                val deductions = dbl("deductions", 0.0)
                val netPay = p["netPay"]?.let { dbl("netPay", baseSalary + allowances - deductions) }
                    ?: (baseSalary + allowances - deductions)
                val item = PayrollRecord(
                    id = id,
                    instituteId = bundle.institute.id,
                    teacherId = teacherId,
                    month = month,
                    baseSalary = baseSalary,
                    allowances = allowances,
                    deductions = deductions,
                    netPay = netPay,
                    paymentStatus = str("paymentStatus", "pending")
                )
                val next = bundle.payroll.toMutableList()
                val idx = next.indexOfFirst { it.id == id }
                if (idx >= 0) next[idx] = item else next.add(0, item)
                bundle.copy(payroll = next)
            }

            "UPSERT_CALENDAR_EVENT" -> {
                val id = str("id", "evt-${System.currentTimeMillis()}")
                val item = CalendarEvent(
                    id = id,
                    instituteId = bundle.institute.id,
                    title = str("title"),
                    date = str("date", todayIso),
                    category = str("category", "academic"),
                    location = optStr("location"),
                    description = str("description")
                )
                val next = bundle.calendarEvents.toMutableList()
                val idx = next.indexOfFirst { it.id == id }
                if (idx >= 0) next[idx] = item else next.add(item)
                bundle.copy(calendarEvents = next)
            }

            "DELETE_CALENDAR_EVENT" -> {
                val id = str("id")
                bundle.copy(calendarEvents = bundle.calendarEvents.filterNot { it.id == id })
            }

            "CREATE_ANNOUNCEMENT" -> {
                val item = Announcement(
                    id = str("id", "ann-${System.currentTimeMillis()}"),
                    instituteId = bundle.institute.id,
                    title = str("title"),
                    body = str("body"),
                    priority = str("priority", "normal"),
                    targetRole = str("targetRole", "all"),
                    authorName = actorName,
                    createdAt = nowIso
                )
                bundle.copy(announcements = listOf(item) + bundle.announcements)
            }

            "UPSERT_CLASS" -> {
                val id = str("id", "cls-${System.currentTimeMillis()}")
                val existing = bundle.classes.find { it.id == id }
                val gradeLevel = str("gradeLevel", existing?.gradeLevel ?: "Grade 10")
                val section = str("section", existing?.section ?: "A")
                val rawFee = if (p.containsKey("defaultFee")) dbl("defaultFee", 0.0) else (existing?.defaultFee ?: 0.0)
                val defaultFee = if (rawFee > 0.0) Math.round(rawFee).toDouble() else null
                val subjects = strList("subjects")?.distinctBy { it.lowercase() }
                    ?: existing?.subjects ?: emptyList()
                val item = ClassSection(
                    id = id,
                    instituteId = bundle.institute.id,
                    name = str("name", "$gradeLevel - $section"),
                    gradeLevel = gradeLevel,
                    section = section,
                    classTeacherId = if (p.containsKey("classTeacherId")) str("classTeacherId") else existing?.classTeacherId.orEmpty(),
                    room = if (p.containsKey("room")) str("room") else existing?.room.orEmpty(),
                    subjects = subjects,
                    defaultFee = defaultFee,
                    academicYear = str("academicYear", existing?.academicYear ?: bundle.institute.academicYear)
                )
                val nextClasses = bundle.classes.toMutableList()
                val idx = nextClasses.indexOfFirst { it.id == id }
                if (idx >= 0) nextClasses[idx] = item else nextClasses.add(item)
                val nextCatalog = normalizeCatalog(bundle.institute.classCatalog + item.gradeLevel)
                bundle.copy(
                    classes = nextClasses,
                    institute = bundle.institute.copy(classCatalog = nextCatalog)
                )
            }

            "DELETE_CLASS" -> {
                val id = str("id")
                bundle.copy(
                    classes = bundle.classes.filterNot { it.id == id },
                    timetable = bundle.timetable.filterNot { it.classId == id },
                    classTests = bundle.classTests.filterNot { it.classId == id },
                    subjects = bundle.subjects.map { sub ->
                        sub.copy(classIds = sub.classIds.filterNot { it == id })
                    }
                )
            }

            "UPSERT_SUBJECT" -> {
                val name = str("name")
                if (name.isBlank()) return bundle
                val id = str("id", "sub-${System.currentTimeMillis()}")
                val existing = bundle.subjects.find { it.id == id }
                val item = SubjectRecord(
                    id = id,
                    instituteId = bundle.institute.id,
                    code = str(
                        "code",
                        existing?.code ?: "${name.replace(Regex("[^a-zA-Z0-9]"), "").take(4).uppercase().ifBlank { "SUB" }}-${(100..999).random()}"
                    ).uppercase(),
                    name = name,
                    gradeLevel = if (p.containsKey("gradeLevel")) str("gradeLevel") else existing?.gradeLevel.orEmpty(),
                    department = str("department", existing?.department ?: "Academic Core"),
                    description = str("description", existing?.description.orEmpty()),
                    credits = max(0.0, dbl("credits", existing?.credits ?: 3.0)),
                    weeklyPeriods = max(1, intVal("weeklyPeriods", existing?.weeklyPeriods ?: 4)),
                    passingScore = dbl("passingScore", existing?.passingScore ?: 60.0).coerceIn(1.0, 100.0),
                    maxScore = max(1.0, dbl("maxScore", existing?.maxScore ?: 100.0)),
                    teacherIds = strList("teacherIds") ?: existing?.teacherIds ?: emptyList(),
                    classIds = strList("classIds") ?: existing?.classIds ?: emptyList(),
                    status = if (str("status") == "archived") "archived" else "active",
                    createdAt = existing?.createdAt ?: todayIso
                )
                val nextSubjects = bundle.subjects.toMutableList()
                val idx = nextSubjects.indexOfFirst { it.id == id }
                if (idx >= 0) nextSubjects[idx] = item else nextSubjects.add(item)
                bundle.copy(subjects = nextSubjects)
            }

            "DELETE_SUBJECT" -> {
                val id = str("id")
                val target = bundle.subjects.find { it.id == id }
                val nextSubjects = bundle.subjects.filterNot { it.id == id }
                val nextClasses = if (target != null) {
                    bundle.classes.map { c -> c.copy(subjects = c.subjects.filterNot { it == target.name }) }
                } else {
                    bundle.classes
                }
                val nextTeachers = if (target != null) {
                    bundle.teachers.map { t -> t.copy(subjects = t.subjects.filterNot { it == target.name }) }
                } else {
                    bundle.teachers
                }
                bundle.copy(subjects = nextSubjects, classes = nextClasses, teachers = nextTeachers)
            }

            "UPSERT_TEACHER" -> {
                val id = str("id", "tch-${System.currentTimeMillis()}")
                val existing = bundle.teachers.find { it.id == id }
                val item = TeacherProfile(
                    id = id,
                    instituteId = bundle.institute.id,
                    employeeNo = str("employeeNo", existing?.employeeNo ?: "FAC-${System.currentTimeMillis().toString().takeLast(4)}"),
                    fullName = str("fullName", existing?.fullName ?: "Teacher"),
                    email = if (p.containsKey("email")) str("email") else existing?.email.orEmpty(),
                    phone = if (p.containsKey("phone")) str("phone") else existing?.phone.orEmpty(),
                    department = str("department", existing?.department ?: "Academic Faculty"),
                    subjects = strList("subjects")?.distinctBy { it.lowercase() }
                        ?: existing?.subjects ?: emptyList(),
                    baseSalary = dbl("baseSalary", existing?.baseSalary ?: 50000.0),
                    allowances = dbl("allowances", existing?.allowances ?: 0.0),
                    deductions = dbl("deductions", existing?.deductions ?: 0.0),
                    status = if (str("status", existing?.status ?: "active") == "on_leave") "on_leave" else "active"
                )
                val nextTeachers = bundle.teachers.toMutableList()
                val idx = nextTeachers.indexOfFirst { it.id == id }
                if (idx >= 0) nextTeachers[idx] = item else nextTeachers.add(item)

                val assignedSectionIds = strList("classTeacherSectionIds")?.toSet()
                val nextClasses = if (assignedSectionIds != null) {
                    bundle.classes.map { cls ->
                        when {
                            cls.id in assignedSectionIds -> cls.copy(classTeacherId = id)
                            cls.classTeacherId == id -> cls.copy(classTeacherId = "")
                            else -> cls
                        }
                    }
                } else {
                    bundle.classes
                }
                bundle.copy(teachers = nextTeachers, classes = nextClasses)
            }

            "DELETE_TEACHER" -> {
                val id = str("id")
                bundle.copy(
                    teachers = bundle.teachers.filterNot { it.id == id },
                    classes = bundle.classes.map { c -> if (c.classTeacherId == id) c.copy(classTeacherId = "") else c },
                    timetable = bundle.timetable.map { t -> if (t.teacherId == id) t.copy(teacherId = "") else t },
                    subjects = bundle.subjects.map { s -> s.copy(teacherIds = s.teacherIds.filterNot { it == id }) }
                )
            }

            "UPSERT_STUDENT" -> {
                val id = str("id", "stu-${System.currentTimeMillis()}")
                val existingIdx = bundle.students.indexOfFirst { it.id == id }
                val prev = if (existingIdx >= 0) bundle.students[existingIdx] else null
                val targetClassId = str("classId", prev?.classId.orEmpty())
                val requestedRoll = str("rollNo")
                val resolvedRoll = if (requestedRoll.isNotBlank()) {
                    val parsed = parseRollNumber(requestedRoll)
                    if (parsed != null) formatRollNumber(parsed, max(2, requestedRoll.length)) else requestedRoll
                } else {
                    prev?.rollNo ?: getNextSectionRollNo(bundle.students, targetClassId, prev?.id)
                }

                val shifts = computeRollNoShifts(
                    students = bundle.students,
                    classId = targetClassId,
                    targetRollNo = resolvedRoll,
                    excludeStudentId = prev?.id
                )
                val shiftMap = shifts.associate { it.studentId to it.nextRollNo }
                val shiftedStudents = bundle.students.map { s ->
                    val nextRoll = shiftMap[s.id]
                    if (nextRoll != null) s.copy(rollNo = nextRoll) else s
                }.toMutableList()

                val resolvedAdmNo = str("admissionNo").ifBlank {
                    prev?.admissionNo?.takeIf { it.isNotBlank() }
                        ?: generateNextNumericAdmissionNo(shiftedStudents, prev?.id)
                }

                val history = if (prev != null && prev.classId != targetClassId && prev.classId.isNotBlank()) {
                    val updated = prev.sectionHistory.toMutableList()
                    if (updated.isEmpty()) {
                        updated.add(StudentSectionHistoryEntry(classId = prev.classId, from = "", to = todayIso))
                    } else {
                        val last = updated.last()
                        updated[updated.lastIndex] = last.copy(to = todayIso)
                    }
                    updated.add(StudentSectionHistoryEntry(classId = targetClassId, from = todayIso, to = null))
                    updated
                } else {
                    prev?.sectionHistory ?: emptyList()
                }

                val monthlyFee = if (p.containsKey("monthlyFee")) {
                    val f = dbl("monthlyFee", 0.0)
                    if (f > 0.0) Math.round(f).toDouble() else 0.0
                } else {
                    prev?.monthlyFee ?: 0.0
                }

                val targetClass = bundle.classes.find { it.id == targetClassId }
                val item = StudentRecord(
                    id = id,
                    instituteId = bundle.institute.id,
                    admissionNo = resolvedAdmNo,
                    fullName = str("fullName", prev?.fullName ?: "Student"),
                    classId = targetClassId,
                    section = str("section", targetClass?.section ?: prev?.section ?: "A"),
                    rollNo = resolvedRoll,
                    phone = if (p.containsKey("phone")) str("phone") else prev?.phone.orEmpty(),
                    guardianRelation = str("guardianRelation", prev?.guardianRelation ?: "parent"),
                    guardianName = if (p.containsKey("guardianName")) str("guardianName") else prev?.guardianName.orEmpty(),
                    guardianEmail = if (p.containsKey("guardianEmail")) str("guardianEmail") else prev?.guardianEmail.orEmpty(),
                    guardianPhone = if (p.containsKey("guardianPhone")) str("guardianPhone") else prev?.guardianPhone.orEmpty(),
                    dob = if (p.containsKey("dob")) str("dob") else prev?.dob.orEmpty(),
                    address = if (p.containsKey("address")) str("address") else prev?.address.orEmpty(),
                    bloodGroup = str("bloodGroup", prev?.bloodGroup ?: "Not Set").ifBlank { "Not Set" },
                    monthlyFee = monthlyFee,
                    photoUrl = if (p.containsKey("photoUrl")) str("photoUrl") else prev?.photoUrl.orEmpty(),
                    photoKey = if (p.containsKey("photoKey")) str("photoKey") else prev?.photoKey.orEmpty(),
                    sectionHistory = history,
                    status = str("status", prev?.status ?: "active")
                )

                val idxAfterShift = shiftedStudents.indexOfFirst { it.id == id }
                if (idxAfterShift >= 0) shiftedStudents[idxAfterShift] = item else shiftedStudents.add(item)
                bundle.copy(students = shiftedStudents)
            }

            "DELETE_STUDENT" -> {
                val id = str("id")
                bundle.copy(
                    students = bundle.students.filterNot { it.id == id },
                    leaveRequests = bundle.leaveRequests.filterNot { it.studentId == id }
                )
            }

            "UPSERT_TIMETABLE_SLOT" -> {
                val classId = str("classId")
                val subject = str("subject")
                if (classId.isBlank() || subject.isBlank()) return bundle
                val day = str("dayOfWeek", "Mon")
                val period = intVal("periodNumber", 1).coerceIn(1, 12)
                val id = str("id", "tt-$classId-$day-$period")
                val item = TimetableSlot(
                    id = id,
                    instituteId = bundle.institute.id,
                    classId = classId,
                    dayOfWeek = day,
                    periodNumber = period,
                    startTime = str("startTime", "08:30"),
                    endTime = str("endTime", "09:15"),
                    subject = subject,
                    teacherId = str("teacherId"),
                    room = str("room")
                )
                val next = bundle.timetable.toMutableList()
                val idx = next.indexOfFirst { it.id == id }
                if (idx >= 0) next[idx] = item else next.add(item)
                bundle.copy(timetable = next)
            }

            "DELETE_TIMETABLE_SLOT" -> {
                val id = str("id")
                bundle.copy(timetable = bundle.timetable.filterNot { it.id == id })
            }

            "SUBMIT_LEAVE_REQUEST" -> {
                val item = LeaveRequest(
                    id = str("id", "lv-${System.currentTimeMillis()}"),
                    instituteId = bundle.institute.id,
                    requesterRole = str("requesterRole", "student"),
                    studentId = optStr("studentId"),
                    teacherId = optStr("teacherId"),
                    applicantName = str("applicantName", actorName),
                    category = str("category", "sick"),
                    startDate = str("startDate", todayIso),
                    endDate = str("endDate", todayIso),
                    reason = str("reason"),
                    status = "pending",
                    createdAt = todayIso
                )
                bundle.copy(leaveRequests = listOf(item) + bundle.leaveRequests)
            }

            "REVIEW_LEAVE_REQUEST" -> {
                val id = str("id")
                val nextStatus = if (str("status") == "approved") "approved" else "rejected"
                val note = optStr("reviewNote")
                var updatedLeave: LeaveRequest? = null
                val nextLeaves = bundle.leaveRequests.map { lr ->
                    if (lr.id == id) {
                        lr.copy(status = nextStatus, reviewNote = note ?: lr.reviewNote).also {
                            updatedLeave = it
                        }
                    } else lr
                }
                val lv = updatedLeave
                val nextAttendance = if (
                    nextStatus == "approved" &&
                    lv != null &&
                    lv.requesterRole != "teacher" &&
                    !lv.studentId.isNullOrBlank()
                ) {
                    val stu = bundle.students.find { it.id == lv.studentId }
                    val startD = runCatching { LocalDate.parse(lv.startDate.take(10)) }.getOrNull()
                    val endD = runCatching { LocalDate.parse(lv.endDate.take(10)) }.getOrNull()
                    if (stu != null && stu.classId.isNotBlank() && startD != null && endD != null && !endD.isBefore(startD)) {
                        val holidayDates = bundle.calendarEvents
                            .filter { it.category.equals("holiday", ignoreCase = true) }
                            .map { it.date.take(10) }
                            .toSet()
                        val autoNote = lv.reason.trim().take(160).let { r ->
                            if (r.isNotBlank()) "Approved leave: $r" else "Approved leave"
                        }
                        val attList = bundle.attendance.toMutableList()
                        var cursor: LocalDate = startD
                        var steps = 0
                        while (!cursor.isAfter(endD) && steps < 180) {
                            val dateIso = cursor.toString()
                            if (cursor.dayOfWeek != java.time.DayOfWeek.SUNDAY && dateIso !in holidayDates) {
                                val idx = attList.indexOfFirst { it.studentId == stu.id && it.date == dateIso }
                                if (idx >= 0) {
                                    val existing = attList[idx]
                                    if (existing.status == "absent") {
                                        attList[idx] = existing.copy(
                                            status = "excused",
                                            note = existing.note?.takeIf { it.isNotBlank() } ?: autoNote,
                                            markedBy = actorName,
                                            updatedAt = nowIso
                                        )
                                    }
                                } else {
                                    attList.add(
                                        AttendanceRecord(
                                            id = "att-${stu.id}-$dateIso",
                                            instituteId = bundle.institute.id,
                                            studentId = stu.id,
                                            classId = stu.classId,
                                            date = dateIso,
                                            status = "excused",
                                            note = autoNote,
                                            markedBy = actorName,
                                            updatedAt = nowIso
                                        )
                                    )
                                }
                            }
                            cursor = cursor.plusDays(1)
                            steps += 1
                        }
                        attList
                    } else {
                        bundle.attendance
                    }
                } else {
                    bundle.attendance
                }
                bundle.copy(leaveRequests = nextLeaves, attendance = nextAttendance)
            }

            "UPDATE_INSTITUTE" -> {
                val rawFees = p["classDefaultFees"] as? Map<*, *>
                val nextFees = if (rawFees != null) {
                    buildMap<String, Double> {
                        for ((k, v) in rawFees) {
                            val key = k?.toString()?.trim().orEmpty()
                            val amt = (v as? Number)?.toDouble() ?: v?.toString()?.toDoubleOrNull() ?: 0.0
                            if (key.isNotBlank() && amt > 0.0) put(key, Math.round(amt).toDouble())
                        }
                    }
                } else {
                    bundle.institute.classDefaultFees
                }
                val nextCatalog = strList("classCatalog")?.let { normalizeCatalog(it) }
                    ?: bundle.institute.classCatalog

                bundle.copy(
                    institute = bundle.institute.copy(
                        name = if (p.containsKey("name")) str("name", bundle.institute.name) else bundle.institute.name,
                        instituteType = if (p.containsKey("instituteType")) str("instituteType", bundle.institute.instituteType) else bundle.institute.instituteType,
                        code = if (p.containsKey("code")) str("code", bundle.institute.code) else bundle.institute.code,
                        tagline = if (p.containsKey("tagline")) str("tagline", bundle.institute.tagline) else bundle.institute.tagline,
                        address = if (p.containsKey("address")) str("address", bundle.institute.address) else bundle.institute.address,
                        phone = if (p.containsKey("phone")) str("phone", bundle.institute.phone) else bundle.institute.phone,
                        email = if (p.containsKey("email")) str("email", bundle.institute.email) else bundle.institute.email,
                        academicYear = if (p.containsKey("academicYear")) str("academicYear", bundle.institute.academicYear) else bundle.institute.academicYear,
                        logoUrl = if (p.containsKey("logoUrl")) str("logoUrl", bundle.institute.logoUrl) else bundle.institute.logoUrl,
                        classCatalog = nextCatalog,
                        classDefaultFees = nextFees
                    )
                )
            }

            else -> bundle
        }
    }
}
