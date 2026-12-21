package edu.oakridge.campus.ui

import android.graphics.BitmapFactory
import android.util.Base64
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedContentTransitionScope
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Logout
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.credentials.CredentialManager
import androidx.credentials.CustomCredential
import androidx.credentials.GetCredentialRequest
import androidx.credentials.exceptions.GetCredentialCancellationException
import com.google.android.libraries.identity.googleid.GetGoogleIdOption
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential
import edu.oakridge.campus.BuildConfig
import edu.oakridge.campus.data.CampusRepository
import edu.oakridge.campus.data.UnauthorizedException
import edu.oakridge.campus.data.computeRollNoShifts
import edu.oakridge.campus.data.getNextSectionRollNo
import edu.oakridge.campus.data.sortStudentsByClassAndRoll
import edu.oakridge.campus.data.sortStudentsByRollNo
import edu.oakridge.campus.model.*
import edu.oakridge.campus.ui.theme.*
import edu.oakridge.campus.util.PdfAndWhatsAppUtils
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.time.LocalDate
import kotlin.math.max
import kotlin.math.roundToInt

private data class PendingConfirmation(
    val title: String,
    val message: String,
    val confirmLabel: String,
    val isDestructive: Boolean = false,
    val type: String,
    val payload: Map<String, Any?>,
    val notice: String,
    val onConfirmed: (() -> Unit)? = null
)

private val PopupEnterEasing = CubicBezierEasing(0.16f, 1f, 0.3f, 1f)
private val PopupExitEasing = CubicBezierEasing(0.4f, 0f, 1f, 1f)

private val DEFAULT_SECTION_SUBJECTS = listOf("Urdu", "English")
private val SUGGESTED_SUBJECTS = listOf(
    "Urdu", "English", "Mathematics", "Science", "Islamiat",
    "Social Studies", "Computer Science", "Physics", "Chemistry", "Biology"
)
private val EARLY_YEARS_CLASS_OPTIONS = listOf("PG", "Nursery", "Prep")
private val NUMBERED_CLASS_OPTIONS = (1..12).map { "Class $it" }
private val BLOOD_GROUP_OPTIONS = listOf("Not Set", "A+", "A-", "B+", "B-", "AB+", "AB-", "O+", "O-")
private val HONORIFIC_PREFIXES = setOf("dr", "mr", "mrs", "ms", "miss", "prof", "sir", "madam", "principal")

private fun extractFirstName(fullName: String): String {
    val parts = fullName.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
    for (part in parts) {
        val clean = part.replace(Regex("[^a-zA-Z0-9]"), "")
        if (clean.isEmpty()) continue
        if (HONORIFIC_PREFIXES.contains(clean.lowercase()) && parts.size > 1) continue
        return clean
    }
    return "User"
}

private fun extractClassToken(gradeLevelOrName: String): String {
    val trimmed = gradeLevelOrName.trim()
    val stripped = trimmed.replace(Regex("^(grade|class|std|standard)\\s+", RegexOption.IGNORE_CASE), "")
    val clean = stripped.replace(Regex("[^a-zA-Z0-9]"), "")
    return clean.ifBlank { "Class" }
}

private fun buildStudentTempPassword(gradeLevelOrClassName: String, rollNo: String, studentFullName: String): String {
    val classToken = extractClassToken(gradeLevelOrClassName)
    val rollToken = rollNo.trim().replace(Regex("\\s+"), "").ifBlank { "01" }
    val firstName = extractFirstName(studentFullName)
    return "$classToken$rollToken$firstName"
}

private fun buildParentTempPassword(gradeLevelOrClassName: String, rollNo: String, parentFullName: String): String {
    val classToken = extractClassToken(gradeLevelOrClassName)
    val rollToken = rollNo.trim().replace(Regex("\\s+"), "").ifBlank { "01" }
    val parentFirst = extractFirstName(parentFullName)
    return "$classToken$rollToken$parentFirst"
}

private fun buildTeacherTempPassword(payrollAmount: Double, teacherFullName: String): String {
    val amountToken = max(0.0, payrollAmount).roundToInt().toString()
    val firstName = extractFirstName(teacherFullName)
    return "$amountToken$firstName"
}

private fun isPasswordAlreadySet(bundle: InstituteBundle, credentialKey: String): Boolean {
    return bundle.credentialStatuses[credentialKey]?.mustChangePassword == false
}

private fun normalizeSubjectList(raw: List<String>): List<String> {
    val seen = mutableSetOf<String>()
    val out = mutableListOf<String>()
    for (item in raw) {
        val label = item.trim().take(60)
        if (label.isBlank()) continue
        if (seen.add(label.lowercase())) out.add(label)
    }
    return out
}

private fun getEffectiveSectionSubjects(section: ClassSection?): List<String> {
    val list = normalizeSubjectList(section?.subjects.orEmpty())
    return if (list.isNotEmpty()) list else DEFAULT_SECTION_SUBJECTS
}

private fun sortClassLabels(labels: List<String>): List<String> {
    fun rank(label: String): Pair<Int, Int> {
        val low = label.trim().lowercase()
        return when {
            low == "pg" || low == "playgroup" || low == "play group" -> 0 to 0
            low == "nursery" -> 0 to 1
            low == "prep" || low == "kg" -> 0 to 2
            else -> {
                val num = Regex("\\b(?:class|grade|std)\\s*(\\d{1,2})\\b|^(\\d{1,2})$", RegexOption.IGNORE_CASE)
                    .find(label)?.let { m -> (m.groupValues[1].ifBlank { m.groupValues[2] }).toIntOrNull() }
                if (num != null) 1 to num else 2 to 0
            }
        }
    }
    return labels.sortedWith(compareBy<String> { rank(it).first }.thenBy { rank(it).second }.thenBy { it.lowercase() })
}

private fun mergeClassLabels(classCatalog: List<String>, sections: List<ClassSection>): List<String> {
    val seen = mutableSetOf<String>()
    val out = mutableListOf<String>()
    for (raw in classCatalog + sections.map { it.gradeLevel.trim().ifBlank { it.name } }) {
        val label = raw.trim().take(40)
        if (label.isBlank()) continue
        if (seen.add(label.lowercase())) out.add(label)
    }
    return sortClassLabels(out)
}

private fun <T> eduNexContentSpec(): AnimatedContentTransitionScope<T>.() -> ContentTransform = {
    (fadeIn(animationSpec = tween(200, easing = PopupEnterEasing)) +
        slideInVertically(animationSpec = tween(200, easing = PopupEnterEasing)) { it / 24 })
        .togetherWith(fadeOut(animationSpec = tween(150, easing = PopupExitEasing)))
}

@Composable
private fun EduNexPopupDialog(
    onDismissRequest: () -> Unit,
    dismissOnBackdrop: Boolean = true,
    title: @Composable () -> Unit,
    text: @Composable () -> Unit,
    confirmButton: @Composable () -> Unit,
    dismissButton: (@Composable () -> Unit)? = null
) {
    val visibleState = remember { MutableTransitionState(false).apply { targetState = true } }
    val scope = rememberCoroutineScope()
    val slideOffsetPx = with(LocalDensity.current) { 8.dp.roundToPx() }
    val exitOffsetPx = with(LocalDensity.current) { 6.dp.roundToPx() }
    var closing by remember { mutableStateOf(false) }

    fun dismissWithAnimation() {
        if (!dismissOnBackdrop || closing) return
        closing = true
        visibleState.targetState = false
        scope.launch {
            delay(150L)
            onDismissRequest()
        }
    }

    Dialog(
        onDismissRequest = { dismissWithAnimation() },
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false,
            dismissOnBackPress = dismissOnBackdrop,
            dismissOnClickOutside = false
        )
    ) {
        Box(
            modifier = Modifier.fillMaxSize(),
            contentAlignment = Alignment.Center
        ) {
            AnimatedVisibility(
                visibleState = visibleState,
                enter = fadeIn(animationSpec = tween(durationMillis = 180, easing = PopupEnterEasing)),
                exit = fadeOut(animationSpec = tween(durationMillis = 150, easing = PopupExitEasing))
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(Color(0xFF0F172A).copy(alpha = 0.45f))
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                            enabled = dismissOnBackdrop
                        ) { dismissWithAnimation() }
                )
            }

            AnimatedVisibility(
                visibleState = visibleState,
                enter = fadeIn(animationSpec = tween(durationMillis = 200, easing = PopupEnterEasing)) +
                    scaleIn(
                        initialScale = 0.96f,
                        animationSpec = tween(durationMillis = 200, easing = PopupEnterEasing)
                    ) +
                    slideInVertically(
                        animationSpec = tween(durationMillis = 200, easing = PopupEnterEasing)
                    ) { slideOffsetPx },
                exit = fadeOut(animationSpec = tween(durationMillis = 150, easing = PopupExitEasing)) +
                    scaleOut(
                        targetScale = 0.97f,
                        animationSpec = tween(durationMillis = 150, easing = PopupExitEasing)
                    ) +
                    slideOutVertically(
                        animationSpec = tween(durationMillis = 150, easing = PopupExitEasing)
                    ) { exitOffsetPx }
            ) {
                Surface(
                    shape = RoundedCornerShape(20.dp),
                    color = WarmCream,
                    contentColor = SlateInk,
                    tonalElevation = 0.dp,
                    shadowElevation = 12.dp,
                    border = BorderStroke(1.dp, HairlineBorder),
                    modifier = Modifier
                        .padding(horizontal = 20.dp, vertical = 24.dp)
                        .fillMaxWidth()
                        .widthIn(max = 460.dp)
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null
                        ) {}
                ) {
                    Column(
                        modifier = Modifier.padding(22.dp),
                        verticalArrangement = Arrangement.spacedBy(14.dp)
                    ) {
                        ProvideTextStyle(
                            MaterialTheme.typography.titleLarge.copy(
                                fontWeight = FontWeight.SemiBold,
                                color = SlateInk
                            )
                        ) {
                            title()
                        }
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .weight(1f, fill = false)
                        ) {
                            ProvideTextStyle(
                                MaterialTheme.typography.bodyMedium.copy(color = SlateInk)
                            ) {
                                text()
                            }
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            dismissButton?.invoke()
                            confirmButton()
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CampusApp() {
    val context = LocalContext.current
    val repo = remember { CampusRepository(context) }
    val scope = rememberCoroutineScope()

    val initialAuth = remember { repo.loadSession() }
    val initialBundle = remember {
        initialAuth?.let { repo.loadCachedBundle(it.user.instituteId, it.user.id) }
    }

    var auth by remember { mutableStateOf(initialAuth) }
    var bundle by remember { mutableStateOf(initialBundle) }
    var activeTab by remember { mutableIntStateOf(repo.loadSavedTab()) }
    var tabHistory by remember { mutableStateOf<List<Int>>(emptyList()) }
    fun navigateToTab(nextTab: Int, resetHistory: Boolean = false) {
        if (resetHistory) {
            tabHistory = emptyList()
            activeTab = nextTab
            repo.saveTab(nextTab)
            return
        }
        if (nextTab == activeTab) return
        val updated = if (tabHistory.lastOrNull() == activeTab) tabHistory else tabHistory + activeTab
        tabHistory = updated.takeLast(20)
        activeTab = nextTab
        repo.saveTab(nextTab)
    }
    var pendingCount by remember {
        mutableIntStateOf(
            initialAuth?.let { repo.getPendingCount(it.user.instituteId, it.user.id) } ?: 0
        )
    }

    var errorMsg by remember { mutableStateOf<String?>(null) }
    var loading by remember { mutableStateOf(false) }

    // Connection Endpoint Settings Modal
    var showEndpointDialog by remember { mutableStateOf(false) }
    var endpointDraft by remember { mutableStateOf(repo.getApiBaseUrl()) }

    // Password change state
    var showPasswordDialog by remember { mutableStateOf(false) }
    var currentPwDraft by remember { mutableStateOf("") }
    var newPwDraft by remember { mutableStateOf("") }
    var confirmPwDraft by remember { mutableStateOf("") }

    // Multi-campus login selection
    var pendingSelection by remember { mutableStateOf<LoginOutcome.RequiresInstituteSelection?>(null) }

    // Global Save / Delete confirmation dialog
    var pendingConfirm by remember { mutableStateOf<PendingConfirmation?>(null) }
    var pendingToastShown by remember { mutableStateOf(false) }
    LaunchedEffect(pendingCount) {
        if (pendingCount == 0) pendingToastShown = false
    }

    fun handleUnauthorized() {
        repo.clearSession()
        auth = null
        bundle = null
        pendingCount = 0
        pendingToastShown = false
        Toast.makeText(context, "Session expired. Please sign in again.", Toast.LENGTH_LONG).show()
    }

    fun commitMutation(
        type: String,
        payload: Map<String, Any?>,
        notice: String?,
        onConfirmed: (() -> Unit)? = null
    ) {
        val currentAuth = auth ?: return
        val currentBundle = bundle ?: return
        val mut = PendingSyncMutation(
            mutationId = "and-${System.currentTimeMillis()}-${(100..999).random()}",
            type = type,
            payload = payload,
            queuedAt = java.time.Instant.now().toString()
        )
        val (optimistic, nextPending) = repo.queueOnly(
            instituteId = currentAuth.user.instituteId,
            userId = currentAuth.user.id,
            mutation = mut,
            currentBundle = currentBundle,
            actorName = currentAuth.user.displayName
        )
        bundle = optimistic
        pendingCount = nextPending
        onConfirmed?.invoke()
        val showPendingNotice = !pendingToastShown
        if (showPendingNotice) pendingToastShown = true
        val msg = when {
            !notice.isNullOrBlank() && showPendingNotice -> "$notice (Pending sync)"
            !notice.isNullOrBlank() -> notice
            showPendingNotice -> "Saved to pending sync."
            else -> null
        }
        if (msg != null) {
            Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
        }
    }

    fun requestConfirmation(
        title: String,
        message: String,
        confirmLabel: String = "Confirm & Save",
        isDestructive: Boolean = false,
        type: String,
        payload: Map<String, Any?>,
        notice: String,
        onConfirmed: (() -> Unit)? = null
    ) {
        if (!isDestructive) {
            commitMutation(
                type = type,
                payload = payload,
                notice = notice,
                onConfirmed = onConfirmed
            )
            return
        }
        pendingConfirm = PendingConfirmation(
            title = title,
            message = message,
            confirmLabel = confirmLabel,
            isDestructive = isDestructive,
            type = type,
            payload = payload,
            notice = notice,
            onConfirmed = onConfirmed
        )
    }

    fun commitConfirmedMutation(conf: PendingConfirmation) {
        commitMutation(conf.type, conf.payload, conf.notice, conf.onConfirmed)
    }

    fun commitBatchMutations(
        items: List<Pair<String, Map<String, Any?>>>,
        notice: String?
    ) {
        val currentAuth = auth ?: return
        var workingBundle = bundle ?: return
        if (items.isEmpty()) return
        var nextPending = pendingCount
        val stamp = System.currentTimeMillis()
        items.forEachIndexed { idx, (type, payload) ->
            val mut = PendingSyncMutation(
                mutationId = "and-$stamp-$idx-${(100..999).random()}",
                type = type,
                payload = payload,
                queuedAt = java.time.Instant.now().toString()
            )
            val (optimistic, pendingSize) = repo.queueOnly(
                instituteId = currentAuth.user.instituteId,
                userId = currentAuth.user.id,
                mutation = mut,
                currentBundle = workingBundle,
                actorName = currentAuth.user.displayName
            )
            workingBundle = optimistic
            nextPending = pendingSize
        }
        bundle = workingBundle
        pendingCount = nextPending
        val showPendingNotice = !pendingToastShown
        if (showPendingNotice) pendingToastShown = true
        val msg = when {
            !notice.isNullOrBlank() && showPendingNotice -> "$notice (Pending sync)"
            !notice.isNullOrBlank() -> notice
            showPendingNotice -> "Saved to pending sync."
            else -> null
        }
        if (msg != null) {
            Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
        }
    }

    // Validate restored session + flush offline queue in background + auto-sync every 5 minutes
    LaunchedEffect(auth?.token) {
        val restored = auth ?: return@LaunchedEffect
        runCatching {
            val refreshed = repo.refreshSessionMe(restored.token)
            if (refreshed != null) {
                auth = refreshed
            }
            val activeAuth = refreshed ?: restored
            val (synced, remaining) = repo.flushPending(
                activeAuth.token,
                activeAuth.user.instituteId,
                activeAuth.user.id
            )
            if (synced != null) bundle = synced
            pendingCount = remaining
        }.onFailure { err ->
            if (err is UnauthorizedException) {
                handleUnauthorized()
            }
        }
        while (true) {
            delay(5 * 60 * 1000L)
            val activeAuth = auth ?: break
            runCatching {
                val (synced, remaining) = repo.flushPending(
                    activeAuth.token,
                    activeAuth.user.instituteId,
                    activeAuth.user.id
                )
                if (synced != null) bundle = synced
                pendingCount = remaining
            }.onFailure { err ->
                if (err is UnauthorizedException) {
                    handleUnauthorized()
                }
            }
        }
    }

    // Endpoint Config Dialog (available on both Login and Logged-in screens)
    if (showEndpointDialog) {
        EduNexPopupDialog(
            onDismissRequest = { showEndpointDialog = false },
            title = { Text("Workspace Connection", fontWeight = FontWeight.SemiBold) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        "Configure the EduNex web address used to sync campuses and records.",
                        style = MaterialTheme.typography.bodySmall,
                        color = SlateMuted
                    )
                    OutlinedTextField(
                        value = endpointDraft,
                        onValueChange = { endpointDraft = it },
                        label = { Text("Workspace URL") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedButton(onClick = { endpointDraft = BuildConfig.API_BASE_URL }) {
                            Text("edunexpro.vercel.app")
                        }
                        OutlinedButton(onClick = { endpointDraft = BuildConfig.DEV_API_BASE_URL }) {
                            Text("Dev Preview")
                        }
                        OutlinedButton(onClick = { endpointDraft = BuildConfig.SHARED_API_BASE_URL }) {
                            Text("Shared Preview")
                        }
                        OutlinedButton(onClick = { endpointDraft = BuildConfig.LOCAL_API_BASE_URL }) {
                            Text("Emulator Local")
                        }
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        repo.setApiBaseUrl(endpointDraft)
                        showEndpointDialog = false
                        Toast.makeText(context, "Connection address saved.", Toast.LENGTH_SHORT).show()
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = ForestGreen)
                ) {
                    Text("Save", color = WarmCream)
                }
            },
            dismissButton = {
                TextButton(onClick = { showEndpointDialog = false }) { Text("Cancel") }
            }
        )
    }

    // (Global confirm dialog rendered after feature dialogs below for proper modal stacking)

    // ==================== AUTH GATE SCREEN ====================
    if (auth == null) {
        val initialGoogleSetup = remember { repo.loadPendingGoogleSetup() }
        var googleSetup by remember { mutableStateOf(initialGoogleSetup) }
        var googleLoading by remember { mutableStateOf(false) }
        var authMode by remember { mutableStateOf(if (initialGoogleSetup != null) "create" else "login") } // "login" | "create"
        var selectedRole by remember { mutableStateOf("admin") }
        var identifier by remember { mutableStateOf("") }
        var password by remember { mutableStateOf("") }
        var showPw by remember { mutableStateOf(false) }
        var institutes by remember { mutableStateOf<List<PublicInstitute>>(emptyList()) }

        // Create Admin state
        var instType by remember { mutableStateOf("School") }
        var instName by remember { mutableStateOf("") }
        var instCode by remember { mutableStateOf("") }
        var adminName by remember { mutableStateOf(initialGoogleSetup?.displayName.orEmpty()) }
        var adminTitle by remember { mutableStateOf("Principal") }
        var adminPhone by remember { mutableStateOf("") }
        var adminEmail by remember { mutableStateOf(initialGoogleSetup?.email.orEmpty()) }
        var adminPassword by remember { mutableStateOf("") }
        var adminConfirmPw by remember { mutableStateOf("") }

        fun applyGoogleOutcome(outcome: GoogleLoginOutcome) {
            when (outcome) {
                is GoogleLoginOutcome.RequiresInstituteSelection -> {
                    pendingSelection = LoginOutcome.RequiresInstituteSelection(
                        outcome.selectionToken,
                        outcome.institutes
                    )
                }
                is GoogleLoginOutcome.Authenticated -> {
                    googleSetup = null
                    auth = outcome.auth
                    scope.launch {
                        runCatching {
                            repo.fetchBundle(
                                outcome.auth.token,
                                outcome.auth.user.instituteId,
                                outcome.auth.user.id
                            )
                        }.onSuccess { data ->
                            bundle = data
                            pendingCount = repo.getPendingCount(
                                outcome.auth.user.instituteId,
                                outcome.auth.user.id
                            )
                        }
                    }
                }
                is GoogleLoginOutcome.NeedsInstituteSetup -> {
                    googleSetup = outcome.profile
                    adminEmail = outcome.profile.email
                    if (adminName.isBlank() && outcome.profile.displayName.isNotBlank()) {
                        adminName = outcome.profile.displayName
                    }
                    errorMsg = null
                    authMode = "create"
                }
            }
        }

        fun launchGoogleAdminAuth(autoAdvanceOnUnmatched: Boolean) {
            googleLoading = true
            errorMsg = null
            scope.launch {
                runCatching {
                    val existing = googleSetup
                    if (existing != null) {
                        repo.loginWithFirebaseGoogle(existing, autoAdvanceOnUnmatched)
                    } else {
                        val cm = CredentialManager.create(context)
                        val googleIdOption = GetGoogleIdOption.Builder()
                            .setFilterByAuthorizedAccounts(false)
                            .setServerClientId(FirebaseConfig.OAUTH_CLIENT_ID)
                            .setAutoSelectEnabled(false)
                            .build()
                        val request = GetCredentialRequest.Builder()
                            .addCredentialOption(googleIdOption)
                            .build()
                        val result = cm.getCredential(request = request, context = context)
                        val cred = result.credential
                        if (cred !is CustomCredential ||
                            cred.type != GoogleIdTokenCredential.TYPE_GOOGLE_ID_TOKEN_CREDENTIAL
                        ) {
                            throw IllegalStateException("Unexpected Google credential response.")
                        }
                        val googleCred = GoogleIdTokenCredential.createFrom(cred.data)
                        val firebaseProfile = repo.exchangeGoogleIdTokenForFirebase(googleCred.idToken)
                        repo.loginWithFirebaseGoogle(firebaseProfile, autoAdvanceOnUnmatched)
                    }
                }.onSuccess { outcome ->
                    applyGoogleOutcome(outcome)
                }.onFailure { err ->
                    errorMsg = when (err) {
                        is GetCredentialCancellationException -> "Google sign-in was cancelled."
                        else -> err.message ?: "Google sign-in failed. You can continue with Phone & Password."
                    }
                }
                googleLoading = false
            }
        }

        LaunchedEffect(showEndpointDialog) {
            runCatching { repo.fetchPublicInstitutes() }
                .onSuccess {
                    institutes = it
                }
        }

        BackHandler(enabled = authMode == "create" && pendingSelection == null && !showEndpointDialog) {
            authMode = "login"
            errorMsg = null
        }

        pendingSelection?.let { sel ->
            EduNexPopupDialog(
                onDismissRequest = { pendingSelection = null },
                title = { Text("Choose Your Campus", fontWeight = FontWeight.SemiBold) },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            "Your account is linked to multiple institutions:",
                            style = MaterialTheme.typography.bodySmall,
                            color = SlateMuted
                        )
                        sel.institutes.forEach { choice ->
                            Card(
                                onClick = {
                                    loading = true
                                    scope.launch {
                                        runCatching {
                                            val res = repo.selectInstitute(sel.selectionToken, choice.instituteId)
                                            val data = repo.fetchBundle(res.token, res.user.instituteId, res.user.id)
                                            res to data
                                        }.onSuccess { (res, data) ->
                                            pendingSelection = null
                                            auth = res
                                            bundle = data
                                            pendingCount = repo.getPendingCount(res.user.instituteId, res.user.id)
                                        }.onFailure { err ->
                                            errorMsg = err.message ?: "Could not open workspace"
                                        }
                                        loading = false
                                    }
                                },
                                border = BorderStroke(1.dp, HairlineBorder),
                                colors = CardDefaults.cardColors(containerColor = WarmCream),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Column(Modifier.padding(12.dp)) {
                                    Text(choice.name, fontWeight = FontWeight.SemiBold, color = SlateInk)
                                    Text(
                                        "${choice.instituteType} · ${choice.code} · ${choice.displayName}",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = SlateMuted
                                    )
                                }
                            }
                        }
                    }
                },
                confirmButton = {},
                dismissButton = {
                    TextButton(onClick = { pendingSelection = null }) { Text("Back") }
                }
            )
        }

        Scaffold(
            topBar = {
                TopAppBar(
                    title = {
                        Column {
                            Text("EduNex", fontWeight = FontWeight.Bold)
                            Text(
                                "One Platform. Every Institution.",
                                style = MaterialTheme.typography.labelSmall,
                                color = SlateMuted
                            )
                        }
                    },
                    actions = {
                        IconButton(onClick = {
                            endpointDraft = repo.getApiBaseUrl()
                            showEndpointDialog = true
                        }) {
                            Icon(Icons.Default.Settings, contentDescription = "Connection Settings")
                        }
                    },
                    colors = TopAppBarDefaults.topAppBarColors(containerColor = WarmCream)
                )
            },
            containerColor = WarmCream
        ) { padding ->
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding)
                    .verticalScroll(rememberScrollState())
                    .padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    FilterChip(
                        selected = authMode == "login",
                        onClick = { authMode = "login"; errorMsg = null },
                        label = { Text("Portal Sign In") },
                        modifier = Modifier.weight(1f)
                    )
                    FilterChip(
                        selected = authMode == "create",
                        onClick = { authMode = "create"; errorMsg = null },
                        label = { Text("Create Admin Account") },
                        modifier = Modifier.weight(1f)
                    )
                }

                AnimatedContent(
                    targetState = authMode,
                    transitionSpec = eduNexContentSpec(),
                    label = "auth_mode_transition"
                ) { mode ->
                    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                        if (mode == "login") {
                            Text("Select Portal Role", fontWeight = FontWeight.SemiBold, color = SlateInk)
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                listOf(
                                    "admin" to "Admin",
                                    "teacher" to "Teacher",
                                    "parent" to "Parent",
                                    "student" to "Student"
                                ).forEach { (roleKey, label) ->
                                    FilterChip(
                                        selected = selectedRole == roleKey,
                                        onClick = { selectedRole = roleKey; errorMsg = null },
                                        label = { Text(label) }
                                    )
                                }
                            }

                            val roleHint = when (selectedRole) {
                                "teacher" -> "First login temp password: NetPay + FirstName (e.g. 50000Elena)"
                                "parent" -> "First login temp password: Class + RollNo + ParentFirstName"
                                "student" -> "First login temp password: Class + RollNo + FirstName"
                                else -> "Sign in with your administrator phone number (email is used for updates only)."
                            }
                            Text(roleHint, style = MaterialTheme.typography.bodySmall, color = SlateMuted)

                            OutlinedTextField(
                                value = identifier,
                                onValueChange = { identifier = it },
                                label = { Text("Registered Phone Number") },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth()
                            )

                            OutlinedTextField(
                                value = password,
                                onValueChange = { password = it },
                                label = { Text("Password") },
                                singleLine = true,
                                visualTransformation = if (showPw) VisualTransformation.None else PasswordVisualTransformation(),
                                trailingIcon = {
                                    IconButton(onClick = { showPw = !showPw }) {
                                        Icon(
                                            if (showPw) Icons.Default.VisibilityOff else Icons.Default.Visibility,
                                            contentDescription = "Toggle password"
                                        )
                                    }
                                },
                                modifier = Modifier.fillMaxWidth()
                            )

                            errorMsg?.let { msg ->
                                Card(
                                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer),
                                    shape = RoundedCornerShape(12.dp),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Text(
                                        msg,
                                        color = MaterialTheme.colorScheme.onErrorContainer,
                                        style = MaterialTheme.typography.bodySmall,
                                        modifier = Modifier.padding(12.dp)
                                    )
                                }
                            }

                            Button(
                                enabled = !loading && identifier.isNotBlank() && password.isNotBlank(),
                                onClick = {
                                    val cleanedPhone = identifier.trim()
                                    if (cleanedPhone.isBlank() || cleanedPhone.contains("@") || cleanedPhone.none { it.isDigit() }) {
                                        errorMsg = "Please enter a valid phone number. Login is by phone number only (email is used for updates only)."
                                        return@Button
                                    }
                                    loading = true
                                    errorMsg = null
                                    scope.launch {
                                        runCatching {
                                            when (val outcome = repo.loginWithPassword(cleanedPhone, password, selectedRole)) {
                                                is LoginOutcome.RequiresInstituteSelection -> {
                                                    pendingSelection = outcome
                                                    null
                                                }
                                                is LoginOutcome.Authenticated -> {
                                                    val data = repo.fetchBundle(
                                                        outcome.auth.token,
                                                        outcome.auth.user.instituteId,
                                                        outcome.auth.user.id
                                                    )
                                                    outcome.auth to data
                                                }
                                            }
                                        }.onSuccess { pair ->
                                            if (pair != null) {
                                                auth = pair.first
                                                bundle = pair.second
                                                pendingCount = repo.getPendingCount(
                                                    pair.first.user.instituteId,
                                                    pair.first.user.id
                                                )
                                            }
                                        }.onFailure { err ->
                                            errorMsg = err.message ?: "Unable to sign in"
                                        }
                                        loading = false
                                    }
                                },
                                colors = ButtonDefaults.buttonColors(containerColor = ForestGreen),
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier.fillMaxWidth().height(50.dp)
                            ) {
                                Text(
                                    if (loading) "Signing In..." else "Sign In",
                                    color = WarmCream,
                                    fontWeight = FontWeight.SemiBold
                                )
                            }

                            if (selectedRole == "admin") {
                                OutlinedButton(
                                    enabled = !googleLoading && !loading,
                                    onClick = { launchGoogleAdminAuth(autoAdvanceOnUnmatched = true) },
                                    shape = RoundedCornerShape(12.dp),
                                    border = BorderStroke(1.dp, HairlineBorder),
                                    modifier = Modifier.fillMaxWidth().height(48.dp)
                                ) {
                                    Icon(
                                        Icons.Default.AccountCircle,
                                        contentDescription = null,
                                        tint = ForestGreen,
                                        modifier = Modifier.size(18.dp)
                                    )
                                    Spacer(Modifier.width(8.dp))
                                    Text(
                                        if (googleLoading) "Connecting to Google..." else "Continue with Google (Admin)",
                                        color = SlateInk,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                }
                            }

                            if (institutes.isNotEmpty()) {
                                Spacer(Modifier.height(6.dp))
                                Text(
                                    "Active Institutions (${institutes.size})",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = SlateMuted
                                )
                                institutes.take(4).forEach { inst ->
                                    Card(
                                        border = BorderStroke(1.dp, HairlineBorder),
                                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                                        shape = RoundedCornerShape(12.dp),
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        Row(
                                            modifier = Modifier.padding(12.dp).fillMaxWidth(),
                                            horizontalArrangement = Arrangement.SpaceBetween
                                        ) {
                                            Column {
                                                Text(inst.name, fontWeight = FontWeight.SemiBold, color = SlateInk)
                                                Text("${inst.instituteType} · ${inst.studentCount} students", style = MaterialTheme.typography.bodySmall, color = SlateMuted)
                                            }
                                            Text(inst.code, fontWeight = FontWeight.Bold, color = ForestGreen)
                                        }
                                    }
                                }
                            }
                        } else {
                            Text(
                                "Register your School, Academy, College, or Coaching Center as Administrator.",
                                style = MaterialTheme.typography.bodySmall,
                                color = SlateMuted
                            )
                            val activeGoogle = googleSetup
                            if (activeGoogle != null) {
                                Card(
                                    border = BorderStroke(1.dp, ForestGreen.copy(alpha = 0.35f)),
                                    colors = CardDefaults.cardColors(containerColor = Color(0xFFECFDF5)),
                                    shape = RoundedCornerShape(12.dp),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Column(
                                        modifier = Modifier.padding(12.dp),
                                        verticalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Text(
                                                "Google verified: ${activeGoogle.email}",
                                                style = MaterialTheme.typography.labelLarge,
                                                fontWeight = FontWeight.SemiBold,
                                                color = Color(0xFF064E3B),
                                                modifier = Modifier.weight(1f)
                                            )
                                            TextButton(
                                                onClick = {
                                                    repo.clearPendingGoogleSetup()
                                                    googleSetup = null
                                                    adminEmail = ""
                                                }
                                            ) {
                                                Text("Use a different account", color = ForestGreen)
                                            }
                                        }
                                        if (activeGoogle.autoAdvancedFromLogin) {
                                            Text(
                                                "No admin account exists for this Google email yet. You're already verified — complete the details below without signing in with Google again.",
                                                style = MaterialTheme.typography.bodySmall,
                                                color = Color(0xFF065F46)
                                            )
                                        }
                                    }
                                }
                            } else {
                                OutlinedButton(
                                    enabled = !googleLoading && !loading,
                                    onClick = { launchGoogleAdminAuth(autoAdvanceOnUnmatched = false) },
                                    shape = RoundedCornerShape(12.dp),
                                    border = BorderStroke(1.dp, HairlineBorder),
                                    modifier = Modifier.fillMaxWidth().height(44.dp)
                                ) {
                                    Icon(
                                        Icons.Default.AccountCircle,
                                        contentDescription = null,
                                        tint = ForestGreen,
                                        modifier = Modifier.size(18.dp)
                                    )
                                    Spacer(Modifier.width(8.dp))
                                    Text(
                                        if (googleLoading) "Verifying..." else "Verify Email with Google",
                                        color = SlateInk,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                }
                            }
                            Row(
                                modifier = Modifier.horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                listOf("School", "Academy", "College", "Coaching Center").forEach { t ->
                                    FilterChip(
                                        selected = instType == t,
                                        onClick = { instType = t },
                                        label = { Text(t) }
                                    )
                                }
                            }
                            OutlinedTextField(
                                value = instName,
                                onValueChange = { instName = it },
                                label = { Text("Institution Name") },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth()
                            )
                            OutlinedTextField(
                                value = instCode,
                                onValueChange = { instCode = it.uppercase() },
                                label = { Text("Campus Code (Optional)") },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth()
                            )
                            OutlinedTextField(
                                value = adminName,
                                onValueChange = { adminName = it },
                                label = { Text("Administrator Full Name") },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth()
                            )
                            OutlinedTextField(
                                value = adminTitle,
                                onValueChange = { adminTitle = it },
                                label = { Text("Designation (e.g. Principal)") },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth()
                            )
                            OutlinedTextField(
                                value = adminPhone,
                                onValueChange = { adminPhone = it },
                                label = { Text("Admin Phone Number (Use for login)") },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth()
                            )
                            OutlinedTextField(
                                value = if (googleSetup != null) googleSetup!!.email else adminEmail,
                                onValueChange = { if (googleSetup == null) adminEmail = it },
                                readOnly = googleSetup != null,
                                label = { Text("Admin Email (For updates only)") },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth()
                            )
                            OutlinedTextField(
                                value = adminPassword,
                                onValueChange = { adminPassword = it },
                                label = { Text("Password (min 6 chars)") },
                                singleLine = true,
                                visualTransformation = PasswordVisualTransformation(),
                                modifier = Modifier.fillMaxWidth()
                            )
                            OutlinedTextField(
                                value = adminConfirmPw,
                                onValueChange = { adminConfirmPw = it },
                                label = { Text("Confirm Password") },
                                singleLine = true,
                                visualTransformation = PasswordVisualTransformation(),
                                modifier = Modifier.fillMaxWidth()
                            )

                            errorMsg?.let { msg ->
                                Card(
                                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer),
                                    shape = RoundedCornerShape(12.dp),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Text(
                                        msg,
                                        color = MaterialTheme.colorScheme.onErrorContainer,
                                        style = MaterialTheme.typography.bodySmall,
                                        modifier = Modifier.padding(12.dp)
                                    )
                                }
                            }

                            Button(
                                enabled = !loading && instName.isNotBlank() && adminName.isNotBlank() &&
                                    adminPhone.isNotBlank() && adminPassword.length >= 6,
                                onClick = {
                                    if (adminPassword != adminConfirmPw) {
                                        errorMsg = "Passwords do not match"
                                        return@Button
                                    }
                                    loading = true
                                    errorMsg = null
                                    scope.launch {
                                        runCatching {
                                            val activeGoogle = googleSetup
                                            val resolvedEmail = activeGoogle?.email ?: adminEmail
                                            val res = try {
                                                repo.registerInstitute(
                                                    instituteName = instName,
                                                    instituteType = instType,
                                                    instituteCode = instCode,
                                                    adminName = adminName,
                                                    adminTitle = adminTitle,
                                                    phone = adminPhone,
                                                    email = resolvedEmail,
                                                    password = adminPassword,
                                                    firebaseIdToken = activeGoogle?.idToken
                                                )
                                            } catch (err: UnauthorizedException) {
                                                if (!activeGoogle?.refreshToken.isNullOrBlank()) {
                                                    val freshToken = repo.refreshFirebaseIdToken(activeGoogle!!.refreshToken!!)
                                                    val updatedGoogle = activeGoogle.copy(idToken = freshToken)
                                                    repo.savePendingGoogleSetup(updatedGoogle)
                                                    googleSetup = updatedGoogle
                                                    repo.registerInstitute(
                                                        instituteName = instName,
                                                        instituteType = instType,
                                                        instituteCode = instCode,
                                                        adminName = adminName,
                                                        adminTitle = adminTitle,
                                                        phone = adminPhone,
                                                        email = resolvedEmail,
                                                        password = adminPassword,
                                                        firebaseIdToken = freshToken
                                                    )
                                                } else {
                                                    throw err
                                                }
                                            }
                                            val data = repo.fetchBundle(res.token, res.user.instituteId, res.user.id)
                                            res to data
                                        }.onSuccess { (res, data) ->
                                            googleSetup = null
                                            auth = res
                                            bundle = data
                                            pendingCount = 0
                                        }.onFailure { err ->
                                            errorMsg = err.message ?: "Unable to create workspace"
                                        }
                                        loading = false
                                    }
                                },
                                colors = ButtonDefaults.buttonColors(containerColor = ForestGreen),
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier.fillMaxWidth().height(50.dp)
                            ) {
                                Text(
                                    if (loading) "Creating Workspace..." else "Create Admin & Launch",
                                    color = WarmCream,
                                    fontWeight = FontWeight.SemiBold
                                )
                            }
                        }
                    }
                }
            }
        }
        return
    }

    val currentAuth = auth!!

    // Mandatory password update dialog if mustChangePassword
    if (currentAuth.user.mustChangePassword || showPasswordDialog) {
        EduNexPopupDialog(
            dismissOnBackdrop = !currentAuth.user.mustChangePassword,
            onDismissRequest = {
                if (!currentAuth.user.mustChangePassword) showPasswordDialog = false
            },
            title = {
                Text(
                    if (currentAuth.user.mustChangePassword) "Set Your Personal Password" else "Change Password",
                    fontWeight = FontWeight.SemiBold
                )
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        if (currentAuth.user.mustChangePassword)
                            "Please retire your temporary password and choose a personal password (at least 6 characters)."
                        else
                            "Choose a new password for future sign-ins.",
                        style = MaterialTheme.typography.bodySmall,
                        color = SlateMuted
                    )
                    if (!currentAuth.user.mustChangePassword) {
                        OutlinedTextField(
                            value = currentPwDraft,
                            onValueChange = { currentPwDraft = it },
                            label = { Text("Current Password") },
                            singleLine = true,
                            visualTransformation = PasswordVisualTransformation(),
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                    OutlinedTextField(
                        value = newPwDraft,
                        onValueChange = { newPwDraft = it },
                        label = { Text("New Password") },
                        singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = confirmPwDraft,
                        onValueChange = { confirmPwDraft = it },
                        label = { Text("Confirm Password") },
                        singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            },
            confirmButton = {
                Button(
                    enabled = (currentAuth.user.mustChangePassword || currentPwDraft.isNotBlank()) &&
                        newPwDraft.length >= 6 &&
                        newPwDraft == confirmPwDraft,
                    onClick = {
                        scope.launch {
                            runCatching {
                                repo.changePassword(currentAuth.token, newPwDraft, currentPwDraft)
                            }.onSuccess { updatedUser ->
                                auth = currentAuth.copy(user = updatedUser)
                                currentPwDraft = ""
                                newPwDraft = ""
                                confirmPwDraft = ""
                                showPasswordDialog = false
                                Toast.makeText(context, "Password updated.", Toast.LENGTH_SHORT).show()
                            }.onFailure { err ->
                                if (err is UnauthorizedException) handleUnauthorized()
                                else Toast.makeText(context, err.message ?: "Update failed", Toast.LENGTH_SHORT).show()
                            }
                        }
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = ForestGreen)
                ) {
                    Text("Update Password", color = WarmCream)
                }
            },
            dismissButton = {
                TextButton(
                    onClick = {
                        if (currentAuth.user.mustChangePassword) {
                            scope.launch {
                                repo.logout(currentAuth.token)
                                auth = null
                                bundle = null
                                pendingCount = 0
                            }
                        } else {
                            showPasswordDialog = false
                        }
                    }
                ) {
                    Text(if (currentAuth.user.mustChangePassword) "Sign Out" else "Cancel")
                }
            }
        )
    }

    val currentBundle = bundle ?: run {
        LaunchedEffect(currentAuth.token) {
            runCatching {
                repo.fetchBundle(currentAuth.token, currentAuth.user.instituteId, currentAuth.user.id)
            }.onSuccess {
                bundle = it
            }.onFailure { err ->
                if (err is UnauthorizedException) handleUnauthorized()
            }
        }
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                CircularProgressIndicator(color = ForestGreen)
                Text("Loading ${currentAuth.user.displayName} workspace...", color = SlateMuted)
                TextButton(onClick = {
                    scope.launch {
                        repo.logout(currentAuth.token)
                        auth = null
                        bundle = null
                        pendingCount = 0
                    }
                }) {
                    Text("Back to Sign In")
                }
            }
        }
        return
    }

    val role = currentAuth.user.role
    val isAdmin = role == "admin"
    val canTeachOrAdmin = role == "admin" || role == "teacher"
    val activeTeacherId = remember(currentAuth.user.teacherId, currentAuth.user.email, currentBundle.teachers, role) {
        if (role != "teacher") {
            null
        } else {
            currentAuth.user.teacherId?.takeIf { it.isNotBlank() }
                ?: currentBundle.teachers.firstOrNull {
                    it.email.isNotBlank() && it.email.equals(currentAuth.user.email, ignoreCase = true)
                }?.id
                ?: currentAuth.user.id.takeIf { id -> currentBundle.teachers.any { it.id == id } }
        }
    }
    val inchargeClassIds = remember(activeTeacherId, currentBundle.classes) {
        if (activeTeacherId.isNullOrBlank()) emptySet()
        else currentBundle.classes.filter { it.classTeacherId == activeTeacherId }.map { it.id }.toSet()
    }
    val isClassIncharge = role == "teacher" && inchargeClassIds.isNotEmpty()
    val canManageStudentsAndFees = isAdmin || isClassIncharge
    val utcTodayIso = remember { LocalDate.now(java.time.ZoneOffset.UTC).toString() }

    val clipboardManager = LocalClipboardManager.current
    fun copyTempPassword(pw: String) {
        clipboardManager.setText(AnnotatedString(pw))
        Toast.makeText(context, "Temporary password copied.", Toast.LENGTH_SHORT).show()
    }

    // ==================== DIALOG STATES ACROSS MODULES ====================
    // Inline creation callbacks so child "+ Add" selections auto-pick created records
    var onClassCreatedCallback by remember { mutableStateOf<((String) -> Unit)?>(null) }
    var onSectionCreatedCallback by remember { mutableStateOf<((String) -> Unit)?>(null) }
    var onTeacherCreatedCallback by remember { mutableStateOf<((String) -> Unit)?>(null) }
    var onStudentCreatedCallback by remember { mutableStateOf<((String) -> Unit)?>(null) }

    // 1. Add Class Only modal (PG/Nursery/Prep, Class 1..12, Manual)
    var showAddClassOnlyDialog by remember { mutableStateOf(false) }
    var selectedClassPresets by remember { mutableStateOf<Set<String>>(emptySet()) }
    var manualClassDraft by remember { mutableStateOf("") }

    // 2. Section Add / Edit modal
    var showSectionDialog by remember { mutableStateOf(false) }
    var editingSectionId by remember { mutableStateOf<String?>(null) }
    var clsGradeDraft by remember { mutableStateOf("") }
    var clsSectionDraft by remember { mutableStateOf("") }
    var clsDisplayNameDraft by remember { mutableStateOf("") }
    var clsDisplayNameManual by remember { mutableStateOf(false) }
    var clsRoomDraft by remember { mutableStateOf("") }
    var clsYearDraft by remember { mutableStateOf("2026–2027") }
    var clsTeacherIdDraft by remember { mutableStateOf("") }
    var clsSubjectsDraft by remember { mutableStateOf<List<String>>(DEFAULT_SECTION_SUBJECTS) }
    var clsCustomSubjectDraft by remember { mutableStateOf("") }

    // 3. Section Settings modal (room + teacher + per-section subjects)
    var settingsSection by remember { mutableStateOf<ClassSection?>(null) }
    var secNameDraft by remember { mutableStateOf("") }
    var secRoomDraft by remember { mutableStateOf("") }
    var secYearDraft by remember { mutableStateOf("2026–2027") }
    var secTeacherIdDraft by remember { mutableStateOf("") }
    var secSubjectsDraft by remember { mutableStateOf<List<String>>(DEFAULT_SECTION_SUBJECTS) }
    var secCustomSubjectDraft by remember { mutableStateOf("") }

    // 3b. Promote modal (Students / Sections / Classes + Bulk Actions)
    var selectedBulkStudentIds by remember { mutableStateOf<Set<String>>(emptySet()) }
    var showPromoteDialog by remember { mutableStateOf(false) }
    var promoteTab by remember { mutableStateOf("students") }
    var promoteSelectedStudentIds by remember { mutableStateOf<Set<String>>(emptySet()) }
    var promoteSelectedSectionIds by remember { mutableStateOf<Set<String>>(emptySet()) }
    var promoteSelectedGrades by remember { mutableStateOf<Set<String>>(emptySet()) }
    var promoteTargetGrade by remember { mutableStateOf("") }
    var promoteTargetSectionId by remember { mutableStateOf("") }
    var promoteTargetYear by remember { mutableStateOf("2026–2027") }
    var promoteSecMode by remember { mutableStateOf("move") }
    var promoteSecRename by remember { mutableStateOf("") }
    var promoteMergeTargetId by remember { mutableStateOf("") }
    var promoteClassTargets by remember { mutableStateOf<Map<String, String>>(emptyMap()) }

    fun defaultClassYearNow(): String {
        val y = java.time.LocalDate.now().year
        return "$y–${y + 1}"
    }

    fun advanceYearRange(raw: String): String {
        val match = Regex("""(\d{4})\s*([–\-/])\s*(\d{2,4})""").find(raw.trim())
        if (match != null) {
            val start = match.groupValues[1].toIntOrNull() ?: return defaultClassYearNow()
            val sep = match.groupValues[2]
            val endStr = match.groupValues[3]
            val nextStart = start + 1
            val nextEnd = if (endStr.length == 2) {
                ((endStr.toIntOrNull() ?: (start + 1) % 100) + 1) % 100
            } else {
                (endStr.toIntOrNull() ?: (start + 1)) + 1
            }
            val endOut = if (endStr.length == 2) nextEnd.toString().padStart(2, '0') else nextEnd.toString()
            return "$nextStart$sep$endOut"
        }
        val single = Regex("""(\d{4})""").find(raw.trim())
        if (single != null) {
            val y = single.groupValues[1].toIntOrNull() ?: return defaultClassYearNow()
            return "${y + 1}"
        }
        return defaultClassYearNow()
    }

    fun suggestNextGrade(current: String, catalog: List<String>): String {
        val idx = catalog.indexOfFirst { it.equals(current, ignoreCase = true) }
        if (idx >= 0 && idx + 1 < catalog.size) return catalog[idx + 1]
        val m = Regex("""^(.*?)(\d+)(.*)$""").find(current.trim())
        if (m != null) {
            val num = m.groupValues[2].toIntOrNull()
            if (num != null && num < 16) {
                return "${m.groupValues[1]}${num + 1}${m.groupValues[3]}".trim()
            }
        }
        return catalog.firstOrNull { !it.equals(current, ignoreCase = true) } ?: current
    }

    fun openPromoteModal(
        initialTab: String,
        studentIds: Set<String> = emptySet(),
        sectionIds: Set<String> = emptySet(),
        gradeLevels: Set<String> = emptySet()
    ) {
        val catalog = mergeClassLabels(currentBundle.institute.classCatalog, currentBundle.classes)
        promoteTab = initialTab
        promoteSelectedStudentIds = studentIds
        promoteSelectedSectionIds = sectionIds
        promoteSelectedGrades = gradeLevels
        promoteSecMode = "move"
        promoteSecRename = ""

        val sampleSec = sectionIds.firstOrNull()?.let { id -> currentBundle.classes.find { it.id == id } }
            ?: studentIds.firstOrNull()?.let { sid ->
                currentBundle.students.find { it.id == sid }?.let { stu ->
                    currentBundle.classes.find { it.id == stu.classId }
                }
            }
            ?: currentBundle.classes.firstOrNull()

        val suggestedGrade = if (sampleSec != null) {
            suggestNextGrade(sampleSec.gradeLevel.ifBlank { sampleSec.name }, catalog)
        } else {
            catalog.firstOrNull().orEmpty()
        }
        promoteTargetGrade = catalog.find { it.equals(suggestedGrade, ignoreCase = true) } ?: catalog.firstOrNull().orEmpty()
        val matchingSec = currentBundle.classes.firstOrNull {
            it.gradeLevel.equals(promoteTargetGrade, ignoreCase = true) && it.id != sampleSec?.id
        } ?: currentBundle.classes.firstOrNull { it.id != sampleSec?.id }
        promoteTargetSectionId = matchingSec?.id.orEmpty()
        promoteMergeTargetId = currentBundle.classes.firstOrNull { !sectionIds.contains(it.id) }?.id.orEmpty()
        promoteTargetYear = if (!sampleSec?.academicYear.isNullOrBlank()) {
            advanceYearRange(sampleSec!!.academicYear)
        } else {
            defaultClassYearNow()
        }
        promoteClassTargets = catalog.associateWith { g -> suggestNextGrade(g, catalog) }
        showPromoteDialog = true
    }

    // 4. Student Add/Edit modal (separate Class + Section + Blood Group)
    var showStudentDialog by remember { mutableStateOf(false) }
    var editingStudentId by remember { mutableStateOf<String?>(null) }
    var stuPresetSectionId by remember { mutableStateOf<String?>(null) }
    var stuNameDraft by remember { mutableStateOf("") }
    var stuGradeDraft by remember { mutableStateOf("") }
    var stuClassIdDraft by remember { mutableStateOf("") }
    var stuRollDraft by remember { mutableStateOf("01") }
    var stuRollAutoFilled by remember { mutableStateOf(false) }
    var stuBloodGroupDraft by remember { mutableStateOf("Not Set") }
    var stuPhoneDraft by remember { mutableStateOf("") }
    var stuGuardianNameDraft by remember { mutableStateOf("") }
    var stuGuardianPhoneDraft by remember { mutableStateOf("") }
    var stuMonthlyFeeDraft by remember { mutableStateOf("") }
    var stuFeeAutoFilled by remember { mutableStateOf(false) }
    var feeFilterGrade by remember { mutableStateOf("all") }
    var feeFilterSectionId by remember { mutableStateOf("all") }
    var stuPhotoUrlDraft by remember { mutableStateOf("") }
    var stuPhotoKeyDraft by remember { mutableStateOf("") }

    // 5. Teacher modal (with multi-select Subjects from Classes + Assign Class Teacher sections)
    var showTeacherDialog by remember { mutableStateOf(false) }
    var editingTeacherId by remember { mutableStateOf<String?>(null) }
    var tchNameDraft by remember { mutableStateOf("") }
    var tchPhoneDraft by remember { mutableStateOf("") }
    var tchDeptDraft by remember { mutableStateOf("Academic Faculty") }
    var tchSalaryDraft by remember { mutableStateOf("50000") }
    var tchSubjectsDraft by remember { mutableStateOf<List<String>>(emptyList()) }
    var tchCustomSubjectDraft by remember { mutableStateOf("") }
    var tchClassTeacherSectionIdsDraft by remember { mutableStateOf<List<String>>(emptyList()) }

    // 6. Attendance Note modal
    var noteTargetStudent by remember { mutableStateOf<StudentRecord?>(null) }
    var attNoteDraft by remember { mutableStateOf("") }

    // 7. Grade Add/Edit modal
    var showGradeDialog by remember { mutableStateOf(false) }
    var editingGradeId by remember { mutableStateOf<String?>(null) }
    var grdStudentIdDraft by remember { mutableStateOf("") }
    var grdSubjectDraft by remember { mutableStateOf("") }
    var grdAssessDraft by remember { mutableStateOf("") }
    var grdScoreDraft by remember { mutableStateOf("85") }
    var grdMaxDraft by remember { mutableStateOf("100") }

    // 7b. Multi-subject Class Test modal (with per-subject total marks + auto-fill from previous test)
    var showClassTestDialog by remember { mutableStateOf(false) }
    var testGradeDraft by remember { mutableStateOf("") }
    var testClassIdDraft by remember { mutableStateOf("") }
    var testNameDraft by remember { mutableStateOf("") }
    var testDateDraft by remember { mutableStateOf(LocalDate.now().toString()) }
    var testTermDraft by remember { mutableStateOf("Term 1") }
    var testSubjectsDraft by remember { mutableStateOf<List<String>>(emptyList()) }
    var testMaxScoresDraft by remember { mutableStateOf<Map<String, String>>(emptyMap()) }
    var testCustomSubjectDraft by remember { mutableStateOf("") }
    var testScoreMapDraft by remember { mutableStateOf<Map<String, String>>(emptyMap()) }
    var testAutoFillHint by remember { mutableStateOf<String?>(null) }

    // 7c. Student/Teacher Overview & Pending Sync dialogs
    var overviewStudentId by remember { mutableStateOf<String?>(null) }
    var overviewTeacherId by remember { mutableStateOf<String?>(null) }
    var showPendingSyncDialog by remember { mutableStateOf(false) }
    var isSyncing by remember { mutableStateOf(false) }
    var stuDirSearch by remember { mutableStateOf("") }

    // 8. Homework Add modal
    var showHomeworkDialog by remember { mutableStateOf(false) }
    val pdfPrefs = remember { context.getSharedPreferences("edunex_pdf_design", android.content.Context.MODE_PRIVATE) }
    var pdfDesignSettings by remember {
        mutableStateOf(
            PdfDesignSettings(
                mode = pdfPrefs.getString("mode", "standard") ?: "standard",
                paletteId = pdfPrefs.getString("paletteId", "forest-gold") ?: "forest-gold",
                primaryColor = pdfPrefs.getString("primaryColor", "#1B4332") ?: "#1B4332",
                secondaryColor = pdfPrefs.getString("secondaryColor", "#2D6A4F") ?: "#2D6A4F",
                accentColor = pdfPrefs.getString("accentColor", "#D97706") ?: "#D97706",
                tintColor = pdfPrefs.getString("tintColor", "#F3EFE6") ?: "#F3EFE6",
                headerTextColor = pdfPrefs.getString("headerTextColor", "#FAF8F4") ?: "#FAF8F4",
                multiColorRibbon = pdfPrefs.getBoolean("multiColorRibbon", true),
                showStudentPositions = pdfPrefs.getBoolean("showStudentPositions", true),
                highlightFailedRed = pdfPrefs.getBoolean("highlightFailedRed", true)
            )
        )
    }
    var showPdfOptionsDialog by remember { mutableStateOf(false) }
    fun savePdfDesignSettings(next: PdfDesignSettings) {
        pdfDesignSettings = next
        pdfPrefs.edit()
            .putString("mode", next.mode)
            .putString("paletteId", next.paletteId)
            .putString("primaryColor", next.primaryColor)
            .putString("secondaryColor", next.secondaryColor)
            .putString("accentColor", next.accentColor)
            .putString("tintColor", next.tintColor)
            .putString("headerTextColor", next.headerTextColor)
            .putBoolean("multiColorRibbon", next.multiColorRibbon)
            .putBoolean("showStudentPositions", next.showStudentPositions)
            .putBoolean("highlightFailedRed", next.highlightFailedRed)
            .apply()
    }
    fun computeClassPositionForStudent(studentId: String, classId: String): String? {
        val peers = currentBundle.students.filter { it.classId == classId }
        val pctByStudent = mutableMapOf<String, Double>()
        for (peer in peers) {
            val gList = currentBundle.grades.filter { it.studentId == peer.id }
            if (gList.isNotEmpty()) {
                pctByStudent[peer.id] = gList.map { it.percentage }.average()
            }
        }
        return computeStudentPositionsByPct(pctByStudent)[studentId]
    }
    var hwClassIdDraft by remember { mutableStateOf("") }
    var hwSubjectDraft by remember { mutableStateOf("") }
    var hwTitleDraft by remember { mutableStateOf("") }
    var hwDueDraft by remember { mutableStateOf(LocalDate.now().plusDays(3).toString()) }

    // 9. Fee Invoice & Payment modals
    var showFeeDialog by remember { mutableStateOf(false) }
    var feeStudentIdDraft by remember { mutableStateOf("") }
    var feeTitleDraft by remember { mutableStateOf("Term Tuition Fee") }
    var feeAmountDraft by remember { mutableStateOf("500") }
    var payTargetInvoice by remember { mutableStateOf<FeeInvoice?>(null) }
    var payAmountDraft by remember { mutableStateOf("") }

    // 10. Calendar Event & Announcement modals
    var showEventDialog by remember { mutableStateOf(false) }
    var evtTitleDraft by remember { mutableStateOf("") }
    var evtDateDraft by remember { mutableStateOf(LocalDate.now().toString()) }
    var evtLocationDraft by remember { mutableStateOf("") }
    var showNoticeDialog by remember { mutableStateOf(false) }
    var noticeTitleDraft by remember { mutableStateOf("") }
    var noticeBodyDraft by remember { mutableStateOf("") }

    // Campus & Schedule tab drilldown state
    var campusSubTab by remember { mutableIntStateOf(0) } // 0: Classes, 1: Students, 2: Teachers
    var openedClassGrade by remember { mutableStateOf<String?>(null) }
    var managingSectionId by remember { mutableStateOf<String?>(null) }
    var moreSubTab by remember { mutableIntStateOf(0) } // 0: Timetable, 1: Calendar, 2: Fees, 3: Grades & HW
    LaunchedEffect(role, canManageStudentsAndFees, activeTab, moreSubTab) {
        if (role == "teacher" && !canManageStudentsAndFees) {
            if (activeTab == 2 || activeTab == 4) {
                activeTab = 1
            }
            if (activeTab == 3 && moreSubTab == 2) {
                moreSubTab = 3
            }
        }
    }
    var teacherAttDateDraft by remember { mutableStateOf(LocalDate.now(java.time.ZoneOffset.UTC).toString()) }
    var classDefaultFeeDraft by remember { mutableStateOf("") }
    var classDefaultFeeSavedFor by remember { mutableStateOf<String?>(null) }

    val allClassLabels = remember(currentBundle.institute.classCatalog, currentBundle.classes) {
        mergeClassLabels(currentBundle.institute.classCatalog, currentBundle.classes)
    }

    val allClassSubjectsPool = remember(currentBundle.classes, tchSubjectsDraft) {
        normalizeSubjectList(
            currentBundle.classes.flatMap { getEffectiveSectionSubjects(it) } + tchSubjectsDraft
        )
    }

    // --- Helper openers ---
    fun getDefaultStudentFeeForClass(gradeLevel: String?): Double {
        val clean = gradeLevel?.trim().orEmpty()
        if (clean.isEmpty()) return 5000.0
        val earlyYears = Regex(
            """^(pg|play\s*group|pre[\s-]*nursery|nursery|prep|preparatory|kg(\s*[-]?\s*[0-9]+)?|kinder\s*garten|montessori|ece|eyfs|toddler|foundation)\b""",
            RegexOption.IGNORE_CASE
        )
        if (earlyYears.containsMatchIn(clean)) return 1000.0
        val explicit = Regex(
            """^(?:class|grade|std|standard|year|yr)?\s*[-:]?\s*(\d{1,2})(?:st|nd|rd|th)?(?:\s*[-/].*)?$""",
            RegexOption.IGNORE_CASE
        ).find(clean)
        if (explicit != null) {
            val level = explicit.groupValues[1].toIntOrNull() ?: return 5000.0
            return when {
                level in 1..4 -> 1000.0
                level in 5..8 -> 1500.0
                level == 9 || level == 10 -> 2000.0
                level == 11 || level == 12 -> 3000.0
                else -> 5000.0
            }
        }
        if (Regex("""\b(fsc|ics|icom|fa)\b""", RegexOption.IGNORE_CASE).containsMatchIn(clean) &&
            Regex("""\b(11|12|i|ii|1|2)\b""", RegexOption.IGNORE_CASE).containsMatchIn(clean)
        ) {
            return 3000.0
        }
        return 5000.0
    }

    fun getPreviousStudentFee(classId: String, excludeStudentId: String? = null): Double? {
        if (classId.isBlank()) return null
        val sameSection = currentBundle.students.filter {
            it.classId == classId && (excludeStudentId == null || it.id != excludeStudentId)
        }
        for (i in sameSection.indices.reversed()) {
            val v = sameSection[i].monthlyFee
            if (v > 0.0) return v
        }
        val sectionIds = sameSection.map { it.id }.toSet()
        for (i in currentBundle.fees.indices.reversed()) {
            val inv = currentBundle.fees[i]
            if (inv.studentId in sectionIds && inv.amountDue > 0.0) {
                return inv.amountDue
            }
        }
        return null
    }

    fun getSavedDefaultFeeForClass(classId: String? = null, gradeLevel: String? = null): Double? {
        val cls = classId?.takeIf { it.isNotBlank() }?.let { id -> currentBundle.classes.find { it.id == id } }
        val sectionFee = cls?.defaultFee?.takeIf { it > 0.0 }
        if (sectionFee != null) return sectionFee
        val key = (gradeLevel?.trim().takeUnless { it.isNullOrEmpty() } ?: cls?.gradeLevel?.trim().orEmpty()).lowercase()
        if (key.isNotEmpty()) {
            val saved = currentBundle.institute.classDefaultFees.entries
                .firstOrNull { it.key.trim().lowercase() == key }
                ?.value
            if (saved != null && saved > 0.0) return saved
        }
        return null
    }

    fun resolveStudentFeePrefill(classId: String, gradeLevel: String?, excludeStudentId: String? = null): Double {
        return getSavedDefaultFeeForClass(classId, gradeLevel)
            ?: getPreviousStudentFee(classId, excludeStudentId)
            ?: getDefaultStudentFeeForClass(gradeLevel)
    }

    fun openStudentEditor(
        stu: StudentRecord? = null,
        presetClassId: String? = null,
        onCreated: ((String) -> Unit)? = null
    ) {
        onStudentCreatedCallback = onCreated
        if (stu != null) {
            val cls = currentBundle.classes.find { it.id == stu.classId }
            editingStudentId = stu.id
            stuPresetSectionId = null
            stuNameDraft = stu.fullName
            stuGradeDraft = cls?.gradeLevel.orEmpty()
            stuClassIdDraft = stu.classId
            stuRollDraft = stu.rollNo
            stuRollAutoFilled = false
            stuBloodGroupDraft = stu.bloodGroup.ifBlank { "Not Set" }
            stuPhoneDraft = stu.phone
            stuGuardianNameDraft = stu.guardianName
            stuGuardianPhoneDraft = stu.guardianPhone
            if (stu.monthlyFee > 0.0) {
                stuMonthlyFeeDraft = stu.monthlyFee.toInt().toString()
                stuFeeAutoFilled = false
            } else {
                val prefilled = resolveStudentFeePrefill(stu.classId, cls?.gradeLevel, stu.id)
                stuMonthlyFeeDraft = prefilled.toInt().toString()
                stuFeeAutoFilled = true
            }
            stuPhotoUrlDraft = stu.photoUrl
            stuPhotoKeyDraft = stu.photoKey
        } else {
            val targetCls = presetClassId?.let { id -> currentBundle.classes.find { it.id == id } }
            editingStudentId = null
            stuPresetSectionId = targetCls?.id
            stuNameDraft = ""
            stuGradeDraft = targetCls?.gradeLevel.orEmpty()
            stuClassIdDraft = targetCls?.id.orEmpty()
            stuRollDraft = targetCls?.let { getNextSectionRollNo(currentBundle.students, it.id) } ?: "01"
            stuRollAutoFilled = targetCls != null
            stuBloodGroupDraft = "Not Set"
            stuPhoneDraft = ""
            stuGuardianNameDraft = ""
            stuGuardianPhoneDraft = ""
            val prefilled = targetCls?.let { resolveStudentFeePrefill(it.id, it.gradeLevel) }
            stuMonthlyFeeDraft = prefilled?.toInt()?.toString().orEmpty()
            stuFeeAutoFilled = prefilled != null
            stuPhotoUrlDraft = ""
            stuPhotoKeyDraft = ""
        }
        showStudentDialog = true
    }

    fun applyPreviousTestTemplate(classId: String) {
        val sec = currentBundle.classes.find { it.id == classId }
        val sectionTests = currentBundle.grades
            .filter { it.classId == classId && !it.assessmentType.equals("homework", ignoreCase = true) }
        val pool = if (sectionTests.isNotEmpty()) {
            sectionTests
        } else {
            currentBundle.grades.filter { !it.assessmentType.equals("homework", ignoreCase = true) }
        }
        val latest = pool
            .groupBy { "${it.gradedAt}::${it.assessmentName.lowercase()}" }
            .values
            .sortedByDescending { list -> list.maxOfOrNull { it.gradedAt } ?: "" }
            .firstOrNull()

        if (!latest.isNullOrEmpty()) {
            val subjects = latest.map { it.subject.trim() }.filter { it.isNotEmpty() }.distinctBy { it.lowercase() }
            val maxMap = mutableMapOf<String, String>()
            subjects.forEach { sub ->
                val rec = latest.firstOrNull { it.subject.equals(sub, ignoreCase = true) }
                val mx = rec?.maxScore ?: 100.0
                maxMap[sub] = if (mx % 1.0 == 0.0) mx.toInt().toString() else mx.toString()
            }
            testSubjectsDraft = subjects
            testMaxScoresDraft = maxMap
            val srcName = latest.first().assessmentName
            testAutoFillHint = if (sectionTests.isNotEmpty()) {
                "Auto-filled from previous test \"$srcName\"."
            } else {
                "Auto-filled from latest campus test \"$srcName\"."
            }
        } else {
            val defaults = getEffectiveSectionSubjects(sec)
            testSubjectsDraft = defaults
            testMaxScoresDraft = defaults.associateWith { "100" }
            testAutoFillHint = null
        }
    }

    fun openClassTestBuilder(preferredClassId: String? = null) {
        val targetCls = preferredClassId?.let { id -> currentBundle.classes.find { it.id == id } }
            ?: currentBundle.classes.firstOrNull()
        testGradeDraft = targetCls?.gradeLevel.orEmpty()
        testClassIdDraft = targetCls?.id.orEmpty()
        testNameDraft = ""
        testDateDraft = LocalDate.now().toString()
        testTermDraft = "Term 1"
        testCustomSubjectDraft = ""
        testScoreMapDraft = emptyMap()
        if (targetCls != null) {
            applyPreviousTestTemplate(targetCls.id)
        } else {
            testSubjectsDraft = DEFAULT_SECTION_SUBJECTS
            testMaxScoresDraft = DEFAULT_SECTION_SUBJECTS.associateWith { "100" }
            testAutoFillHint = null
        }
        showClassTestDialog = true
    }

    fun openTeacherEditor(
        tch: TeacherProfile? = null,
        onCreated: ((String) -> Unit)? = null
    ) {
        onTeacherCreatedCallback = onCreated
        if (tch != null) {
            editingTeacherId = tch.id
            tchNameDraft = tch.fullName
            tchPhoneDraft = tch.phone
            tchDeptDraft = tch.department.ifBlank { "Academic Faculty" }
            tchSalaryDraft = tch.baseSalary.toInt().toString()
            tchSubjectsDraft = normalizeSubjectList(tch.subjects)
            tchCustomSubjectDraft = ""
            tchClassTeacherSectionIdsDraft = currentBundle.classes
                .filter { it.classTeacherId == tch.id }
                .map { it.id }
        } else {
            editingTeacherId = null
            tchNameDraft = ""
            tchPhoneDraft = ""
            tchDeptDraft = "Academic Faculty"
            tchSalaryDraft = "50000"
            tchSubjectsDraft = emptyList()
            tchCustomSubjectDraft = ""
            tchClassTeacherSectionIdsDraft = emptyList()
        }
        showTeacherDialog = true
    }

    fun openSectionCreator(gradeLevel: String, onCreated: ((String) -> Unit)? = null) {
        onSectionCreatedCallback = onCreated
        editingSectionId = null
        clsGradeDraft = gradeLevel
        clsSectionDraft = ""
        clsDisplayNameDraft = ""
        clsDisplayNameManual = false
        clsRoomDraft = ""
        clsYearDraft = currentBundle.classes
            .firstOrNull { it.gradeLevel.equals(gradeLevel, ignoreCase = true) && it.academicYear.isNotBlank() }
            ?.academicYear
            ?: defaultClassYearNow()
        clsTeacherIdDraft = ""
        clsSubjectsDraft = DEFAULT_SECTION_SUBJECTS
        clsCustomSubjectDraft = ""
        showSectionDialog = true
    }

    // ==================== FEATURE DIALOGS (ORDERED FOR CLEAN SUB-DIALOG STACKING) ====================
    settingsSection?.let { sec ->
        var settingsTeacherExpanded by remember { mutableStateOf(false) }
        val selectedTeacherName = currentBundle.teachers.find { it.id == secTeacherIdDraft }?.fullName ?: "Unassigned"
        EduNexPopupDialog(
            onDismissRequest = { settingsSection = null },
            title = { Text("Section Settings · ${sec.name}") },
            text = {
                Column(
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    OutlinedTextField(
                        value = secNameDraft,
                        onValueChange = { secNameDraft = it },
                        label = { Text("Section Display Name") },
                        placeholder = { Text("${sec.gradeLevel} - ${sec.section}") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = secRoomDraft,
                        onValueChange = { secRoomDraft = it },
                        label = { Text("Room / Hall") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = secYearDraft,
                        onValueChange = { secYearDraft = it },
                        label = { Text("Year (e.g. 2026–2027)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Box(modifier = Modifier.fillMaxWidth()) {
                        OutlinedTextField(
                            value = selectedTeacherName,
                            onValueChange = {},
                            readOnly = true,
                            label = { Text("Class Incharge") },
                            trailingIcon = { Icon(Icons.Default.ArrowDropDown, contentDescription = "Select Class Incharge") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                        Box(
                            modifier = Modifier
                                .matchParentSize()
                                .clickable { settingsTeacherExpanded = true }
                        )
                        DropdownMenu(
                            expanded = settingsTeacherExpanded,
                            onDismissRequest = { settingsTeacherExpanded = false }
                        ) {
                            DropdownMenuItem(
                                text = { Text("Unassigned") },
                                onClick = {
                                    settingsTeacherExpanded = false
                                    secTeacherIdDraft = ""
                                }
                            )
                            currentBundle.teachers.forEach { t ->
                                DropdownMenuItem(
                                    text = { Text("${t.fullName} · ${t.department}") },
                                    onClick = {
                                        settingsTeacherExpanded = false
                                        secTeacherIdDraft = t.id
                                    }
                                )
                            }
                            if (isAdmin) {
                                DropdownMenuItem(
                                    text = { Text("+ Add Teacher", color = ForestGreen, fontWeight = FontWeight.SemiBold) },
                                    onClick = {
                                        settingsTeacherExpanded = false
                                        openTeacherEditor(null) { newId -> secTeacherIdDraft = newId }
                                    }
                                )
                            }
                        }
                    }
                    Text("Subjects in ${sec.name} (${secSubjectsDraft.size})", fontWeight = FontWeight.SemiBold)
                    Text(
                        "These subjects are used across grades, tests, homework, and timetable for this section.",
                        style = MaterialTheme.typography.bodySmall,
                        color = SlateMuted
                    )
                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        secSubjectsDraft.forEach { sub ->
                            FilterChip(
                                selected = true,
                                onClick = {
                                    if (secSubjectsDraft.size > 1) {
                                        secSubjectsDraft = secSubjectsDraft.filterNot { it.equals(sub, ignoreCase = true) }
                                    }
                                },
                                label = { Text(if (secSubjectsDraft.size > 1) "$sub ×" else sub) }
                            )
                        }
                    }
                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        SUGGESTED_SUBJECTS.filterNot { sug -> secSubjectsDraft.any { it.equals(sug, ignoreCase = true) } }.forEach { sug ->
                            FilterChip(
                                selected = false,
                                onClick = { secSubjectsDraft = normalizeSubjectList(secSubjectsDraft + sug) },
                                label = { Text("+ $sug") }
                            )
                        }
                    }
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedTextField(
                            value = secCustomSubjectDraft,
                            onValueChange = { secCustomSubjectDraft = it },
                            label = { Text("Add Subject") },
                            singleLine = true,
                            modifier = Modifier.weight(1f)
                        )
                        Button(
                            enabled = secCustomSubjectDraft.trim().isNotBlank(),
                            onClick = {
                                secSubjectsDraft = normalizeSubjectList(secSubjectsDraft + secCustomSubjectDraft)
                                secCustomSubjectDraft = ""
                            },
                            colors = ButtonDefaults.buttonColors(containerColor = ForestGreen)
                        ) { Text("Add", color = WarmCream) }
                    }
                }
            },
            confirmButton = {
                val finalSubjects = normalizeSubjectList(secSubjectsDraft).ifEmpty { DEFAULT_SECTION_SUBJECTS }
                Button(
                    onClick = {
                        val updatedName = secNameDraft.trim().ifBlank { "${sec.gradeLevel} - ${sec.section}" }
                        val payload = mapOf<String, Any?>(
                            "id" to sec.id,
                            "gradeLevel" to sec.gradeLevel,
                            "section" to sec.section,
                            "name" to updatedName,
                            "room" to secRoomDraft.trim(),
                            "academicYear" to secYearDraft.trim().ifBlank { defaultClassYearNow() },
                            "classTeacherId" to secTeacherIdDraft,
                            "subjects" to finalSubjects
                        )
                        settingsSection = null
                        requestConfirmation(
                            title = "Save Section Settings?",
                            message = "Save updated subjects (${finalSubjects.joinToString(", ")}) and room for \"$updatedName\"?",
                            type = "UPSERT_CLASS",
                            payload = payload,
                            notice = "Section settings saved."
                        )
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = ForestGreen)
                ) { Text("Save", color = WarmCream) }
            },
            dismissButton = {
                TextButton(onClick = { settingsSection = null }) { Text("Cancel") }
            }
        )
    }

    noteTargetStudent?.let { stu ->
        val today = LocalDate.now().toString()
        val existingAtt = currentBundle.attendance.find { it.studentId == stu.id && it.date == today }
        EduNexPopupDialog(
            onDismissRequest = { noteTargetStudent = null },
            title = { Text("Attendance Note · ${stu.fullName}") },
            text = {
                OutlinedTextField(
                    value = attNoteDraft,
                    onValueChange = { attNoteDraft = it },
                    label = { Text("Reason / Remark") },
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        val payload = mapOf<String, Any?>(
                            "studentId" to stu.id,
                            "classId" to stu.classId,
                            "date" to today,
                            "status" to (existingAtt?.status ?: "present"),
                            "note" to attNoteDraft.trim()
                        )
                        noteTargetStudent = null
                        commitMutation(
                            type = "UPSERT_ATTENDANCE",
                            payload = payload,
                            notice = "Note saved."
                        )
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = ForestGreen)
                ) { Text("Save", color = WarmCream) }
            },
            dismissButton = {
                TextButton(onClick = { noteTargetStudent = null }) { Text("Cancel") }
            }
        )
    }

    if (showGradeDialog) {
        val selectedStudent = currentBundle.students.find { it.id == grdStudentIdDraft }
        val studentSection = currentBundle.classes.find { it.id == selectedStudent?.classId }
        val gradeSubjects = getEffectiveSectionSubjects(studentSection)
        EduNexPopupDialog(
            onDismissRequest = { showGradeDialog = false },
            title = { Text(if (editingGradeId != null) "Edit Score" else "Record Score") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (editingGradeId == null) {
                        Text("Student", style = MaterialTheme.typography.labelMedium, color = SlateMuted)
                        Row(
                            modifier = Modifier.horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            currentBundle.students.forEach { s ->
                                FilterChip(
                                    selected = grdStudentIdDraft == s.id,
                                    onClick = {
                                        grdStudentIdDraft = s.id
                                        val sec = currentBundle.classes.find { it.id == s.classId }
                                        val subs = getEffectiveSectionSubjects(sec)
                                        if (subs.none { it.equals(grdSubjectDraft, ignoreCase = true) }) {
                                            grdSubjectDraft = subs.first()
                                        }
                                    },
                                    label = { Text(s.fullName) }
                                )
                            }
                            if (isAdmin) {
                                FilterChip(
                                    selected = false,
                                    onClick = {
                                        openStudentEditor(null) { createdId ->
                                            grdStudentIdDraft = createdId
                                            val newStu = currentBundle.students.find { it.id == createdId }
                                            val sec = currentBundle.classes.find { it.id == newStu?.classId }
                                            val subs = getEffectiveSectionSubjects(sec)
                                            if (subs.none { it.equals(grdSubjectDraft, ignoreCase = true) }) {
                                                grdSubjectDraft = subs.first()
                                            }
                                        }
                                    },
                                    label = { Text("+ Add Student", color = ForestGreen, fontWeight = FontWeight.SemiBold) }
                                )
                            }
                        }
                    }
                    Text("Section Subjects", style = MaterialTheme.typography.labelMedium, color = SlateMuted)
                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        gradeSubjects.forEach { sub ->
                            FilterChip(
                                selected = grdSubjectDraft.equals(sub, ignoreCase = true),
                                onClick = { grdSubjectDraft = sub },
                                label = { Text(sub) }
                            )
                        }
                        if (isAdmin) {
                            FilterChip(
                                selected = false,
                                onClick = {
                                    val stu = currentBundle.students.find { it.id == grdStudentIdDraft }
                                    val sec = currentBundle.classes.find { it.id == stu?.classId }
                                    val clean = grdSubjectDraft.trim()
                                    if (sec != null && clean.isNotBlank()) {
                                        val nextSubs = normalizeSubjectList(sec.subjects + clean)
                                        requestConfirmation(
                                            title = "Add Subject to ${sec.name}?",
                                            message = "Add \"$clean\" to ${sec.name}'s subject list?",
                                            type = "UPSERT_CLASS",
                                            payload = mapOf("id" to sec.id, "subjects" to nextSubs),
                                            notice = "Added \"$clean\" to ${sec.name}."
                                        )
                                    } else {
                                        grdSubjectDraft = ""
                                    }
                                },
                                label = {
                                    Text(
                                        if (grdSubjectDraft.isNotBlank() && gradeSubjects.none { it.equals(grdSubjectDraft.trim(), ignoreCase = true) }) {
                                            "+ Save \"${grdSubjectDraft.trim()}\""
                                        } else {
                                            "+ Add Subject"
                                        },
                                        color = ForestGreen,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                }
                            )
                        }
                    }
                    OutlinedTextField(value = grdSubjectDraft, onValueChange = { grdSubjectDraft = it }, label = { Text("Subject (or type new)") }, singleLine = true)
                    OutlinedTextField(value = grdAssessDraft, onValueChange = { grdAssessDraft = it }, label = { Text("Assessment Name") }, singleLine = true)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(value = grdScoreDraft, onValueChange = { grdScoreDraft = it }, label = { Text("Score") }, singleLine = true, modifier = Modifier.weight(1f))
                        OutlinedTextField(value = grdMaxDraft, onValueChange = { grdMaxDraft = it }, label = { Text("Max") }, singleLine = true, modifier = Modifier.weight(1f))
                    }
                }
            },
            confirmButton = {
                Button(
                    enabled = grdStudentIdDraft.isNotBlank() && grdSubjectDraft.isNotBlank() && grdAssessDraft.isNotBlank(),
                    onClick = {
                        val stu = currentBundle.students.find { it.id == grdStudentIdDraft }
                        val payload = mutableMapOf<String, Any?>(
                            "studentId" to grdStudentIdDraft,
                            "classId" to (stu?.classId ?: ""),
                            "subject" to grdSubjectDraft.trim(),
                            "assessmentName" to grdAssessDraft.trim(),
                            "term" to "Term 1",
                            "score" to (grdScoreDraft.toDoubleOrNull() ?: 0.0),
                            "maxScore" to (grdMaxDraft.toDoubleOrNull() ?: 100.0)
                        )
                        if (editingGradeId != null) payload["id"] = editingGradeId
                        showGradeDialog = false
                        requestConfirmation(
                            title = "Save Grade?",
                            message = "Save score for ${stu?.fullName ?: "student"}?",
                            type = "UPSERT_GRADE",
                            payload = payload,
                            notice = "Grade saved."
                        )
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = ForestGreen)
                ) { Text("Save", color = WarmCream) }
            },
            dismissButton = {
                TextButton(onClick = { showGradeDialog = false }) { Text("Cancel") }
            }
        )
    }

    if (showClassTestDialog) {
        val gradeOptions = allClassLabels
        val sectionOptions = if (testGradeDraft.isBlank()) {
            emptyList()
        } else {
            currentBundle.classes.filter { it.gradeLevel.trim().equals(testGradeDraft.trim(), ignoreCase = true) }
        }
        val selectedSectionObj = currentBundle.classes.find { it.id == testClassIdDraft }
        val subjectPool = normalizeSubjectList(
            getEffectiveSectionSubjects(selectedSectionObj) + SUGGESTED_SUBJECTS + testSubjectsDraft
        )
        val sectionStudents = currentBundle.students.filter { it.classId == testClassIdDraft }
        var testClassExpanded by remember { mutableStateOf(false) }
        var testSecExpanded by remember { mutableStateOf(false) }

        EduNexPopupDialog(
            onDismissRequest = { showClassTestDialog = false },
            title = { Text("New Class Test") },
            text = {
                Column(
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    if (!testAutoFillHint.isNullOrBlank()) {
                        Card(
                            colors = CardDefaults.cardColors(containerColor = ForestGreen.copy(alpha = 0.08f)),
                            shape = RoundedCornerShape(10.dp)
                        ) {
                            Text(
                                testAutoFillHint.orEmpty(),
                                modifier = Modifier.padding(10.dp),
                                style = MaterialTheme.typography.bodySmall,
                                color = ForestGreen
                            )
                        }
                    }

                    // Separate Class selector
                    Box(modifier = Modifier.fillMaxWidth()) {
                        OutlinedTextField(
                            value = testGradeDraft,
                            onValueChange = {},
                            readOnly = true,
                            label = { Text("Class") },
                            placeholder = { Text("Select Class") },
                            trailingIcon = { Icon(Icons.Default.ArrowDropDown, contentDescription = "Select Class") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                        Box(
                            modifier = Modifier
                                .matchParentSize()
                                .clickable(enabled = gradeOptions.isNotEmpty() || isAdmin) { testClassExpanded = true }
                        )
                        DropdownMenu(
                            expanded = testClassExpanded,
                            onDismissRequest = { testClassExpanded = false }
                        ) {
                            gradeOptions.forEach { g ->
                                DropdownMenuItem(
                                    text = { Text(g) },
                                    onClick = {
                                        testClassExpanded = false
                                        testGradeDraft = g
                                        val matching = currentBundle.classes.filter {
                                            it.gradeLevel.trim().equals(g.trim(), ignoreCase = true)
                                        }
                                        val nextId = if (matching.size == 1) matching.first().id else ""
                                        testClassIdDraft = nextId
                                        if (nextId.isNotBlank()) applyPreviousTestTemplate(nextId)
                                    }
                                )
                            }
                            if (isAdmin) {
                                DropdownMenuItem(
                                    text = { Text("+ Add Class", color = ForestGreen, fontWeight = FontWeight.SemiBold) },
                                    onClick = {
                                        testClassExpanded = false
                                        selectedClassPresets = emptySet()
                                        manualClassDraft = ""
                                        onClassCreatedCallback = { newGrade ->
                                            testGradeDraft = newGrade
                                            testClassIdDraft = ""
                                        }
                                        showAddClassOnlyDialog = true
                                    }
                                )
                            }
                        }
                    }

                    // Separate Section selector
                    Box(modifier = Modifier.fillMaxWidth()) {
                        OutlinedTextField(
                            value = selectedSectionObj?.section.orEmpty(),
                            onValueChange = {},
                            readOnly = true,
                            enabled = testGradeDraft.isNotBlank() || isAdmin,
                            label = { Text("Section") },
                            placeholder = {
                                Text(
                                    when {
                                        testGradeDraft.isBlank() -> "Select Class or + Add Section"
                                        sectionOptions.isEmpty() -> "No sections in $testGradeDraft"
                                        else -> "Select Section"
                                    }
                                )
                            },
                            trailingIcon = { Icon(Icons.Default.ArrowDropDown, contentDescription = "Select Section") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                        if ((testGradeDraft.isNotBlank() && sectionOptions.isNotEmpty()) || isAdmin) {
                            Box(
                                modifier = Modifier
                                    .matchParentSize()
                                    .clickable { testSecExpanded = true }
                            )
                        }
                        DropdownMenu(
                            expanded = testSecExpanded,
                            onDismissRequest = { testSecExpanded = false }
                        ) {
                            sectionOptions.forEach { sec ->
                                DropdownMenuItem(
                                    text = { Text(if (sec.room.isNotBlank()) "${sec.section} · ${sec.room}" else sec.section) },
                                    onClick = {
                                        testSecExpanded = false
                                        testClassIdDraft = sec.id
                                        applyPreviousTestTemplate(sec.id)
                                    }
                                )
                            }
                            if (isAdmin) {
                                DropdownMenuItem(
                                    text = {
                                        Text(
                                            if (testGradeDraft.isNotBlank()) "+ Add Section in $testGradeDraft" else "+ Add Section",
                                            color = ForestGreen,
                                            fontWeight = FontWeight.SemiBold
                                        )
                                    },
                                    onClick = {
                                        testSecExpanded = false
                                        openSectionCreator(testGradeDraft.ifBlank { gradeOptions.firstOrNull().orEmpty() }) { newSecId ->
                                            val newSec = currentBundle.classes.find { it.id == newSecId }
                                            if (newSec != null && newSec.gradeLevel.isNotBlank()) {
                                                testGradeDraft = newSec.gradeLevel
                                            }
                                            testClassIdDraft = newSecId
                                            applyPreviousTestTemplate(newSecId)
                                        }
                                    }
                                )
                            }
                        }
                    }

                    OutlinedTextField(
                        value = testNameDraft,
                        onValueChange = { testNameDraft = it },
                        label = { Text("Test Name") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(
                            value = testDateDraft,
                            onValueChange = { testDateDraft = it },
                            label = { Text("Date") },
                            singleLine = true,
                            modifier = Modifier.weight(1f)
                        )
                        OutlinedTextField(
                            value = testTermDraft,
                            onValueChange = { testTermDraft = it },
                            label = { Text("Term") },
                            singleLine = true,
                            modifier = Modifier.weight(1f)
                        )
                    }

                    Text("Subjects for this Test", style = MaterialTheme.typography.labelMedium, color = SlateMuted)
                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        subjectPool.forEach { sub ->
                            val picked = testSubjectsDraft.any { it.equals(sub, ignoreCase = true) }
                            FilterChip(
                                selected = picked,
                                onClick = {
                                    if (picked) {
                                        testSubjectsDraft = testSubjectsDraft.filterNot { it.equals(sub, ignoreCase = true) }
                                    } else {
                                        testSubjectsDraft = testSubjectsDraft + sub
                                        if (!testMaxScoresDraft.containsKey(sub)) {
                                            testMaxScoresDraft = testMaxScoresDraft + (sub to "100")
                                        }
                                    }
                                },
                                label = { Text(sub) }
                            )
                        }
                    }
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        OutlinedTextField(
                            value = testCustomSubjectDraft,
                            onValueChange = { testCustomSubjectDraft = it },
                            label = { Text("Custom Subject") },
                            singleLine = true,
                            modifier = Modifier.weight(1f)
                        )
                        OutlinedButton(
                            onClick = {
                                val trimmed = testCustomSubjectDraft.trim()
                                if (trimmed.isNotEmpty() && testSubjectsDraft.none { it.equals(trimmed, ignoreCase = true) }) {
                                    testSubjectsDraft = testSubjectsDraft + trimmed
                                    testMaxScoresDraft = testMaxScoresDraft + (trimmed to "100")
                                }
                                testCustomSubjectDraft = ""
                            }
                        ) {
                            Text("+ Add")
                        }
                    }

                    if (testSubjectsDraft.isNotEmpty()) {
                        Text("Total Marks per Subject", style = MaterialTheme.typography.labelMedium, color = SlateMuted)
                        testSubjectsDraft.forEach { sub ->
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(sub, fontWeight = FontWeight.Medium, color = SlateInk, modifier = Modifier.weight(1f))
                                OutlinedTextField(
                                    value = testMaxScoresDraft[sub] ?: "100",
                                    onValueChange = { v ->
                                        testMaxScoresDraft = testMaxScoresDraft + (sub to v)
                                    },
                                    label = { Text("Total") },
                                    singleLine = true,
                                    modifier = Modifier.width(100.dp)
                                )
                            }
                        }
                    }

                    if (sectionStudents.isNotEmpty() && testSubjectsDraft.isNotEmpty()) {
                        Text("Student Marks (Optional now)", style = MaterialTheme.typography.labelMedium, color = SlateMuted)
                        sectionStudents.forEach { stu ->
                            Card(
                                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f)),
                                shape = RoundedCornerShape(10.dp)
                            ) {
                                Column(
                                    modifier = Modifier.fillMaxWidth().padding(10.dp),
                                    verticalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Text("${stu.rollNo} · ${stu.fullName}", fontWeight = FontWeight.SemiBold, color = SlateInk)
                                    testSubjectsDraft.forEach { sub ->
                                        val key = "${stu.id}::${sub.lowercase()}"
                                        val mx = testMaxScoresDraft[sub] ?: "100"
                                        OutlinedTextField(
                                            value = testScoreMapDraft[key].orEmpty(),
                                            onValueChange = { v ->
                                                testScoreMapDraft = testScoreMapDraft + (key to v)
                                            },
                                            label = { Text("$sub (/$mx)") },
                                            singleLine = true,
                                            modifier = Modifier.fillMaxWidth()
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            },
            confirmButton = {
                Button(
                    enabled = testClassIdDraft.isNotBlank() && testNameDraft.isNotBlank() && testSubjectsDraft.isNotEmpty(),
                    onClick = {
                        val entries = mutableListOf<Map<String, Any?>>()
                        sectionStudents.forEach { stu ->
                            testSubjectsDraft.forEach { sub ->
                                val key = "${stu.id}::${sub.lowercase()}"
                                val rawScore = testScoreMapDraft[key]?.trim().orEmpty()
                                val scoreVal = rawScore.toDoubleOrNull()
                                val maxVal = (testMaxScoresDraft[sub]?.toDoubleOrNull() ?: 100.0).coerceAtLeast(1.0)
                                if (scoreVal != null) {
                                    entries.add(
                                        mapOf(
                                            "id" to "grd-${System.currentTimeMillis()}-${stu.id}-${sub.lowercase().replace(Regex("[^a-z0-9]"), "")}",
                                            "studentId" to stu.id,
                                            "classId" to testClassIdDraft,
                                            "subject" to sub,
                                            "assessmentName" to testNameDraft.trim(),
                                            "assessmentType" to "test",
                                            "term" to testTermDraft.trim().ifBlank { "Term 1" },
                                            "score" to scoreVal.coerceIn(0.0, maxVal),
                                            "maxScore" to maxVal,
                                            "gradedAt" to testDateDraft.trim().ifBlank { LocalDate.now().toString() }
                                        )
                                    )
                                }
                            }
                        }
                        if (entries.isEmpty()) {
                            Toast.makeText(context, "Enter at least one student mark to save the test.", Toast.LENGTH_SHORT).show()
                        } else {
                            showClassTestDialog = false
                            requestConfirmation(
                                title = "Save Class Test?",
                                message = "Save ${entries.size} mark entries for \"${testNameDraft.trim()}\" across ${testSubjectsDraft.size} subject(s)?",
                                type = "UPSERT_BATCH_GRADES",
                                payload = mapOf("entries" to entries),
                                notice = "Class test saved."
                            )
                        }
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = ForestGreen)
                ) { Text("Save Test", color = WarmCream) }
            },
            dismissButton = {
                TextButton(onClick = { showClassTestDialog = false }) { Text("Cancel") }
            }
        )
    }

    if (showHomeworkDialog) {
        val hwSection = currentBundle.classes.find { it.id == hwClassIdDraft }
        val hwSubjects = getEffectiveSectionSubjects(hwSection)
        EduNexPopupDialog(
            onDismissRequest = { showHomeworkDialog = false },
            title = { Text("Assign Homework") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Class / Section", style = MaterialTheme.typography.labelMedium, color = SlateMuted)
                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        currentBundle.classes.forEach { cls ->
                            FilterChip(
                                selected = hwClassIdDraft == cls.id,
                                onClick = {
                                    hwClassIdDraft = cls.id
                                    val subs = getEffectiveSectionSubjects(cls)
                                    if (subs.none { it.equals(hwSubjectDraft, ignoreCase = true) }) {
                                        hwSubjectDraft = subs.first()
                                    }
                                },
                                label = { Text(cls.name) }
                            )
                        }
                        if (isAdmin) {
                            FilterChip(
                                selected = false,
                                onClick = {
                                    openSectionCreator(allClassLabels.firstOrNull().orEmpty()) { createdSecId ->
                                        hwClassIdDraft = createdSecId
                                        val sec = currentBundle.classes.find { it.id == createdSecId }
                                        val subs = getEffectiveSectionSubjects(sec)
                                        if (subs.none { it.equals(hwSubjectDraft, ignoreCase = true) }) {
                                            hwSubjectDraft = subs.first()
                                        }
                                    }
                                },
                                label = { Text("+ Add Section", color = ForestGreen, fontWeight = FontWeight.SemiBold) }
                            )
                        }
                    }
                    Text("Section Subjects", style = MaterialTheme.typography.labelMedium, color = SlateMuted)
                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        hwSubjects.forEach { sub ->
                            FilterChip(
                                selected = hwSubjectDraft.equals(sub, ignoreCase = true),
                                onClick = { hwSubjectDraft = sub },
                                label = { Text(sub) }
                            )
                        }
                        if (isAdmin) {
                            FilterChip(
                                selected = false,
                                onClick = {
                                    val sec = currentBundle.classes.find { it.id == hwClassIdDraft }
                                    val clean = hwSubjectDraft.trim()
                                    if (sec != null && clean.isNotBlank()) {
                                        val nextSubs = normalizeSubjectList(sec.subjects + clean)
                                        requestConfirmation(
                                            title = "Add Subject to ${sec.name}?",
                                            message = "Add \"$clean\" to ${sec.name}'s subject list?",
                                            type = "UPSERT_CLASS",
                                            payload = mapOf("id" to sec.id, "subjects" to nextSubs),
                                            notice = "Added \"$clean\" to ${sec.name}."
                                        )
                                    } else {
                                        hwSubjectDraft = ""
                                    }
                                },
                                label = {
                                    Text(
                                        if (hwSubjectDraft.isNotBlank() && hwSubjects.none { it.equals(hwSubjectDraft.trim(), ignoreCase = true) }) {
                                            "+ Save \"${hwSubjectDraft.trim()}\""
                                        } else {
                                            "+ Add Subject"
                                        },
                                        color = ForestGreen,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                }
                            )
                        }
                    }
                    OutlinedTextField(value = hwSubjectDraft, onValueChange = { hwSubjectDraft = it }, label = { Text("Subject (or type new)") }, singleLine = true)
                    OutlinedTextField(value = hwTitleDraft, onValueChange = { hwTitleDraft = it }, label = { Text("Assignment Title") }, singleLine = true)
                    OutlinedTextField(value = hwDueDraft, onValueChange = { hwDueDraft = it }, label = { Text("Due Date (YYYY-MM-DD)") }, singleLine = true)
                }
            },
            confirmButton = {
                Button(
                    enabled = hwClassIdDraft.isNotBlank() && hwSubjectDraft.isNotBlank() && hwTitleDraft.isNotBlank(),
                    onClick = {
                        val payload = mapOf<String, Any?>(
                            "classId" to hwClassIdDraft,
                            "subject" to hwSubjectDraft.trim(),
                            "title" to hwTitleDraft.trim(),
                            "dueDate" to hwDueDraft.trim()
                        )
                        showHomeworkDialog = false
                        requestConfirmation(
                            title = "Publish Homework?",
                            message = "Publish \"${hwTitleDraft.trim()}\"?",
                            type = "UPSERT_HOMEWORK",
                            payload = payload,
                            notice = "Homework published."
                        )
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = ForestGreen)
                ) { Text("Publish", color = WarmCream) }
            },
            dismissButton = {
                TextButton(onClick = { showHomeworkDialog = false }) { Text("Cancel") }
            }
        )
    }

    if (showPdfOptionsDialog) {
        var draftPdf by remember(showPdfOptionsDialog) { mutableStateOf(pdfDesignSettings) }
        val paletteOptions = listOf(
            Triple("forest-gold", "Forest", "#1B4332" to "#D97706"),
            Triple("royal-indigo", "Indigo", "#1E1B4B" to "#F43F5E"),
            Triple("crimson-slate", "Crimson", "#7F1D1D" to "#CA8A04"),
            Triple("cobalt-sky", "Cobalt", "#1E3A8A" to "#10B981")
        )
        EduNexPopupDialog(
            onDismissRequest = { showPdfOptionsDialog = false },
            title = { Text("Pro PDF Export Options") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        FilterChip(
                            selected = !draftPdf.isPro,
                            onClick = { draftPdf = draftPdf.copy(mode = "standard") },
                            label = { Text("Standard") }
                        )
                        FilterChip(
                            selected = draftPdf.isPro,
                            onClick = { draftPdf = draftPdf.copy(mode = "pro") },
                            label = { Text("Pro Design") }
                        )
                    }
                    Text("Color Theme", style = MaterialTheme.typography.labelMedium, color = SlateMuted)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        paletteOptions.forEach { (id, label, colors) ->
                            FilterChip(
                                selected = draftPdf.isPro && draftPdf.paletteId == id,
                                onClick = {
                                    draftPdf = draftPdf.copy(
                                        mode = "pro",
                                        paletteId = id,
                                        primaryColor = colors.first,
                                        accentColor = colors.second
                                    )
                                },
                                label = { Text(label) }
                            )
                        }
                    }
                    HorizontalDivider(color = HairlineBorder)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text("Show 1st, 2nd, 3rd Positions", fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.bodyMedium)
                            Text("Rank students by % on report & result PDFs", style = MaterialTheme.typography.bodySmall, color = SlateMuted)
                        }
                        Checkbox(
                            checked = draftPdf.showStudentPositions,
                            onCheckedChange = { draftPdf = draftPdf.copy(mode = "pro", showStudentPositions = it) }
                        )
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text("Highlight Failed in Red", fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.bodyMedium)
                            Text("Color failing students & rows red", style = MaterialTheme.typography.bodySmall, color = SlateMuted)
                        }
                        Checkbox(
                            checked = draftPdf.highlightFailedRed,
                            onCheckedChange = { draftPdf = draftPdf.copy(mode = "pro", highlightFailedRed = it) }
                        )
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        savePdfDesignSettings(draftPdf)
                        showPdfOptionsDialog = false
                        Toast.makeText(
                            context,
                            if (draftPdf.isPro) "Pro PDF options saved." else "Standard PDF mode active.",
                            Toast.LENGTH_SHORT
                        ).show()
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = ForestGreen)
                ) { Text("Save Options", color = WarmCream) }
            },
            dismissButton = {
                TextButton(onClick = { showPdfOptionsDialog = false }) { Text("Cancel") }
            }
        )
    }

    if (showFeeDialog) {
        EduNexPopupDialog(
            onDismissRequest = { showFeeDialog = false },
            title = { Text("Create Fee Invoice") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        currentBundle.students.forEach { s ->
                            FilterChip(
                                selected = feeStudentIdDraft == s.id,
                                onClick = { feeStudentIdDraft = s.id },
                                label = { Text(s.fullName) }
                            )
                        }
                        if (isAdmin) {
                            FilterChip(
                                selected = false,
                                onClick = {
                                    openStudentEditor(null) { createdId -> feeStudentIdDraft = createdId }
                                },
                                label = { Text("+ Add Student", color = ForestGreen, fontWeight = FontWeight.SemiBold) }
                            )
                        }
                    }
                    OutlinedTextField(value = feeTitleDraft, onValueChange = { feeTitleDraft = it }, label = { Text("Invoice Title") }, singleLine = true)
                    OutlinedTextField(value = feeAmountDraft, onValueChange = { feeAmountDraft = it }, label = { Text("Amount Due (Rs)") }, singleLine = true)
                }
            },
            confirmButton = {
                Button(
                    enabled = feeStudentIdDraft.isNotBlank() && feeTitleDraft.isNotBlank(),
                    onClick = {
                        val payload = mapOf<String, Any?>(
                            "studentId" to feeStudentIdDraft,
                            "title" to feeTitleDraft.trim(),
                            "term" to "Term 1",
                            "amountDue" to (feeAmountDraft.toDoubleOrNull() ?: 500.0),
                            "amountPaid" to 0.0,
                            "dueDate" to LocalDate.now().plusDays(14).toString()
                        )
                        showFeeDialog = false
                        requestConfirmation(
                            title = "Create Fee Invoice?",
                            message = "Issue invoice \"${feeTitleDraft.trim()}\"?",
                            type = "UPSERT_FEE",
                            payload = payload,
                            notice = "Invoice saved."
                        )
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = ForestGreen)
                ) { Text("Save", color = WarmCream) }
            },
            dismissButton = {
                TextButton(onClick = { showFeeDialog = false }) { Text("Cancel") }
            }
        )
    }

    payTargetInvoice?.let { inv ->
        EduNexPopupDialog(
            onDismissRequest = { payTargetInvoice = null },
            title = { Text("Record Payment · ${inv.title}") },
            text = {
                OutlinedTextField(
                    value = payAmountDraft,
                    onValueChange = { payAmountDraft = it },
                    label = { Text("Payment Amount (Rs)") },
                    singleLine = true
                )
            },
            confirmButton = {
                Button(
                    enabled = (payAmountDraft.toDoubleOrNull() ?: 0.0) > 0.0,
                    onClick = {
                        val amt = payAmountDraft.toDoubleOrNull() ?: 0.0
                        val payload = mapOf<String, Any?>(
                            "invoiceId" to inv.id,
                            "paymentAmount" to amt,
                            "paymentMethod" to "Cash"
                        )
                        payTargetInvoice = null
                        requestConfirmation(
                            title = "Record Payment?",
                            message = "Record payment of Rs $amt?",
                            type = "RECORD_FEE_PAYMENT",
                            payload = payload,
                            notice = "Payment recorded."
                        )
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = ForestGreen)
                ) { Text("Save", color = WarmCream) }
            },
            dismissButton = {
                TextButton(onClick = { payTargetInvoice = null }) { Text("Cancel") }
            }
        )
    }

    if (showEventDialog) {
        EduNexPopupDialog(
            onDismissRequest = { showEventDialog = false },
            title = { Text("Add Calendar Event") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(value = evtTitleDraft, onValueChange = { evtTitleDraft = it }, label = { Text("Event Title") }, singleLine = true)
                    OutlinedTextField(value = evtDateDraft, onValueChange = { evtDateDraft = it }, label = { Text("Date (YYYY-MM-DD)") }, singleLine = true)
                    OutlinedTextField(value = evtLocationDraft, onValueChange = { evtLocationDraft = it }, label = { Text("Location") }, singleLine = true)
                }
            },
            confirmButton = {
                Button(
                    enabled = evtTitleDraft.isNotBlank() && evtDateDraft.isNotBlank(),
                    onClick = {
                        val payload = mapOf<String, Any?>(
                            "title" to evtTitleDraft.trim(),
                            "date" to evtDateDraft.trim(),
                            "category" to "academic",
                            "location" to evtLocationDraft.trim()
                        )
                        showEventDialog = false
                        requestConfirmation(
                            title = "Save Event?",
                            message = "Save calendar event \"${evtTitleDraft.trim()}\"?",
                            type = "UPSERT_CALENDAR_EVENT",
                            payload = payload,
                            notice = "Event saved."
                        )
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = ForestGreen)
                ) { Text("Save", color = WarmCream) }
            },
            dismissButton = {
                TextButton(onClick = { showEventDialog = false }) { Text("Cancel") }
            }
        )
    }

    if (showNoticeDialog) {
        EduNexPopupDialog(
            onDismissRequest = { showNoticeDialog = false },
            title = { Text("Broadcast Notice") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(value = noticeTitleDraft, onValueChange = { noticeTitleDraft = it }, label = { Text("Title") }, singleLine = true)
                    OutlinedTextField(value = noticeBodyDraft, onValueChange = { noticeBodyDraft = it }, label = { Text("Message") })
                }
            },
            confirmButton = {
                Button(
                    enabled = noticeTitleDraft.isNotBlank() && noticeBodyDraft.isNotBlank(),
                    onClick = {
                        val payload = mapOf<String, Any?>(
                            "title" to noticeTitleDraft.trim(),
                            "body" to noticeBodyDraft.trim(),
                            "priority" to "normal",
                            "targetRole" to "all"
                        )
                        showNoticeDialog = false
                        requestConfirmation(
                            title = "Publish Announcement?",
                            message = "Broadcast notice \"${noticeTitleDraft.trim()}\"?",
                            type = "CREATE_ANNOUNCEMENT",
                            payload = payload,
                            notice = "Announcement sent."
                        )
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = ForestGreen)
                ) { Text("Publish", color = WarmCream) }
            },
            dismissButton = {
                TextButton(onClick = { showNoticeDialog = false }) { Text("Cancel") }
            }
        )
    }

    if (showStudentDialog) {
        val gradeOptions = allClassLabels
        val sectionOptions = if (stuGradeDraft.isBlank()) {
            emptyList()
        } else {
            currentBundle.classes.filter { it.gradeLevel.trim().equals(stuGradeDraft.trim(), ignoreCase = true) }
        }
        val selectedSectionObj = currentBundle.classes.find { it.id == stuClassIdDraft }
        val presetSecObj = stuPresetSectionId?.let { id -> currentBundle.classes.find { it.id == id } }
        var classDropdownExpanded by remember { mutableStateOf(false) }
        var sectionDropdownExpanded by remember { mutableStateOf(false) }
        var bloodDropdownExpanded by remember { mutableStateOf(false) }
        val photoPickerLauncher = rememberLauncherForActivityResult(
            contract = ActivityResultContracts.GetContent()
        ) { uri ->
            if (uri != null) {
                val compressed = PdfAndWhatsAppUtils.compressImageUriToDataUrl(context, uri)
                if (compressed != null) {
                    stuPhotoUrlDraft = compressed
                    stuPhotoKeyDraft = ""
                } else {
                    Toast.makeText(context, "Could not load selected photo.", Toast.LENGTH_SHORT).show()
                }
            }
        }
        val previewBitmap = remember(stuPhotoUrlDraft) {
            if (stuPhotoUrlDraft.startsWith("data:image/")) {
                try {
                    val raw = Base64.decode(stuPhotoUrlDraft.substringAfter(","), Base64.DEFAULT)
                    BitmapFactory.decodeByteArray(raw, 0, raw.size)
                } catch (_: Exception) {
                    null
                }
            } else {
                null
            }
        }

        EduNexPopupDialog(
            onDismissRequest = {
                showStudentDialog = false
                onStudentCreatedCallback = null
            },
            title = { Text(if (editingStudentId != null) "Edit Student" else "Add Student") },
            text = {
                Column(
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    if (presetSecObj != null) {
                        Text(
                            "Auto-selected from section: ${presetSecObj.name}",
                            style = MaterialTheme.typography.labelMedium,
                            color = ForestGreen,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        if (previewBitmap != null) {
                            Image(
                                bitmap = previewBitmap.asImageBitmap(),
                                contentDescription = "Student photo",
                                contentScale = ContentScale.Crop,
                                modifier = Modifier.size(52.dp).clip(CircleShape)
                            )
                        } else {
                            Box(
                                modifier = Modifier
                                    .size(52.dp)
                                    .clip(CircleShape)
                                    .background(ForestGreen.copy(alpha = 0.12f)),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(Icons.Default.Person, contentDescription = null, tint = ForestGreen)
                            }
                        }
                        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                OutlinedButton(onClick = { photoPickerLauncher.launch("image/*") }) {
                                    Text("Pick Photo")
                                }
                                if (stuPhotoUrlDraft.isNotBlank() || stuPhotoKeyDraft.isNotBlank()) {
                                    TextButton(onClick = {
                                        stuPhotoUrlDraft = ""
                                        stuPhotoKeyDraft = ""
                                    }) {
                                        Text("Remove")
                                    }
                                }
                            }
                        }
                    }
                    OutlinedTextField(
                        value = if (stuPhotoUrlDraft.startsWith("data:")) "" else stuPhotoUrlDraft,
                        onValueChange = {
                            stuPhotoUrlDraft = it
                            stuPhotoKeyDraft = ""
                        },
                        label = { Text("Photo URL (optional)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = stuNameDraft,
                        onValueChange = { stuNameDraft = it },
                        label = { Text("Student Full Name") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )

                    // Separate Class selector dropdown with + Add Class
                    Box(modifier = Modifier.fillMaxWidth()) {
                        OutlinedTextField(
                            value = stuGradeDraft,
                            onValueChange = {},
                            readOnly = true,
                            label = { Text("Class") },
                            placeholder = { Text("Select Class") },
                            trailingIcon = { Icon(Icons.Default.ArrowDropDown, contentDescription = "Select Class") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                        Box(
                            modifier = Modifier
                                .matchParentSize()
                                .clickable(enabled = gradeOptions.isNotEmpty() || isAdmin) {
                                    classDropdownExpanded = true
                                }
                        )
                        DropdownMenu(
                            expanded = classDropdownExpanded,
                            onDismissRequest = { classDropdownExpanded = false }
                        ) {
                            gradeOptions.forEach { g ->
                                DropdownMenuItem(
                                    text = { Text(g) },
                                    onClick = {
                                        classDropdownExpanded = false
                                        stuGradeDraft = g
                                        stuPresetSectionId = null
                                        val matching = currentBundle.classes.filter {
                                            it.gradeLevel.trim().equals(g.trim(), ignoreCase = true)
                                        }
                                        val nextSecId = if (matching.size == 1) matching.first().id else ""
                                        stuClassIdDraft = nextSecId
                                        if (editingStudentId == null && (stuRollAutoFilled || stuRollDraft.isBlank())) {
                                            stuRollDraft = if (nextSecId.isNotBlank()) {
                                                getNextSectionRollNo(currentBundle.students, nextSecId)
                                            } else "01"
                                            stuRollAutoFilled = nextSecId.isNotBlank()
                                        }
                                        if (editingStudentId == null || stuFeeAutoFilled || stuMonthlyFeeDraft.isBlank()) {
                                            val prefilled = resolveStudentFeePrefill(nextSecId, stuGradeDraft, editingStudentId)
                                            stuMonthlyFeeDraft = prefilled.toInt().toString()
                                            stuFeeAutoFilled = true
                                        }
                                    }
                                )
                            }
                            if (isAdmin) {
                                DropdownMenuItem(
                                    text = { Text("+ Add Class", color = ForestGreen, fontWeight = FontWeight.SemiBold) },
                                    onClick = {
                                        classDropdownExpanded = false
                                        onClassCreatedCallback = { createdGrade ->
                                            stuGradeDraft = createdGrade
                                            stuClassIdDraft = ""
                                            stuPresetSectionId = null
                                        }
                                        selectedClassPresets = emptySet()
                                        manualClassDraft = ""
                                        showAddClassOnlyDialog = true
                                    }
                                )
                            }
                        }
                    }

                    // Separate Section selector dropdown with + Add Section
                    Box(modifier = Modifier.fillMaxWidth()) {
                        OutlinedTextField(
                            value = selectedSectionObj?.let { sec ->
                                if (sec.room.isNotBlank()) "${sec.section} (${sec.room})" else sec.section
                            }.orEmpty(),
                            onValueChange = {},
                            readOnly = true,
                            enabled = stuGradeDraft.isNotBlank(),
                            label = { Text("Section") },
                            placeholder = {
                                Text(
                                    when {
                                        stuGradeDraft.isBlank() -> "Select Class First"
                                        sectionOptions.isEmpty() -> "No sections in $stuGradeDraft"
                                        else -> "Select Section"
                                    }
                                )
                            },
                            trailingIcon = { Icon(Icons.Default.ArrowDropDown, contentDescription = "Select Section") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                        if ((stuGradeDraft.isNotBlank() && sectionOptions.isNotEmpty()) || isAdmin) {
                            Box(
                                modifier = Modifier
                                    .matchParentSize()
                                    .clickable { sectionDropdownExpanded = true }
                            )
                        }
                        DropdownMenu(
                            expanded = sectionDropdownExpanded,
                            onDismissRequest = { sectionDropdownExpanded = false }
                        ) {
                            sectionOptions.forEach { sec ->
                                DropdownMenuItem(
                                    text = {
                                        Text(if (sec.room.isNotBlank()) "${sec.section} · ${sec.room}" else sec.section)
                                    },
                                    onClick = {
                                        sectionDropdownExpanded = false
                                        stuClassIdDraft = sec.id
                                        stuPresetSectionId = null
                                        if (editingStudentId == null && (stuRollAutoFilled || stuRollDraft.isBlank())) {
                                            stuRollDraft = getNextSectionRollNo(currentBundle.students, sec.id)
                                            stuRollAutoFilled = true
                                        }
                                        if (editingStudentId == null || stuFeeAutoFilled || stuMonthlyFeeDraft.isBlank()) {
                                            val prefilled = resolveStudentFeePrefill(sec.id, sec.gradeLevel.ifBlank { stuGradeDraft }, editingStudentId)
                                            stuMonthlyFeeDraft = prefilled.toInt().toString()
                                            stuFeeAutoFilled = true
                                        }
                                    }
                                )
                            }
                            if (isAdmin) {
                                DropdownMenuItem(
                                    text = {
                                        Text(
                                            if (stuGradeDraft.isNotBlank()) "+ Add Section in $stuGradeDraft" else "+ Add Section",
                                            color = ForestGreen,
                                            fontWeight = FontWeight.SemiBold
                                        )
                                    },
                                    onClick = {
                                        sectionDropdownExpanded = false
                                        openSectionCreator(stuGradeDraft.ifBlank { gradeOptions.firstOrNull().orEmpty() }) { createdSecId ->
                                            val createdSec = currentBundle.classes.find { it.id == createdSecId }
                                            if (createdSec != null && createdSec.gradeLevel.isNotBlank()) {
                                                stuGradeDraft = createdSec.gradeLevel
                                            }
                                            stuClassIdDraft = createdSecId
                                            stuPresetSectionId = createdSecId
                                        }
                                    }
                                )
                            }
                        }
                    }

                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        val stuRollShifts = if (stuClassIdDraft.isNotBlank() && stuRollDraft.isNotBlank()) {
                            computeRollNoShifts(currentBundle.students, stuClassIdDraft, stuRollDraft, editingStudentId)
                        } else emptyList()
                        OutlinedTextField(
                            value = stuRollDraft,
                            onValueChange = {
                                stuRollDraft = it
                                stuRollAutoFilled = false
                            },
                            label = { Text("Roll No") },
                            supportingText = when {
                                stuRollShifts.isNotEmpty() -> {
                                    {
                                        Text(
                                            "Roll ${stuRollDraft.trim()} exists — shifts ${stuRollShifts.size} student(s) by +1",
                                            color = Color(0xFFB45309)
                                        )
                                    }
                                }
                                stuRollAutoFilled && stuClassIdDraft.isNotBlank() -> {
                                    { Text("Auto-prefilled: last roll + 1", color = ForestGreen) }
                                }
                                else -> null
                            },
                            singleLine = true,
                            modifier = Modifier.weight(1f)
                        )
                        Box(modifier = Modifier.weight(1.2f)) {
                            OutlinedTextField(
                                value = stuBloodGroupDraft.ifBlank { "Not Set" },
                                onValueChange = {},
                                readOnly = true,
                                label = { Text("Blood Group") },
                                trailingIcon = { Icon(Icons.Default.ArrowDropDown, contentDescription = "Select Blood Group") },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth()
                            )
                            Box(
                                modifier = Modifier
                                    .matchParentSize()
                                    .clickable { bloodDropdownExpanded = true }
                            )
                            DropdownMenu(
                                expanded = bloodDropdownExpanded,
                                onDismissRequest = { bloodDropdownExpanded = false }
                            ) {
                                BLOOD_GROUP_OPTIONS.forEach { bg ->
                                    DropdownMenuItem(
                                        text = { Text(bg) },
                                        onClick = {
                                            bloodDropdownExpanded = false
                                            stuBloodGroupDraft = bg
                                        }
                                    )
                                }
                            }
                        }
                    }

                    OutlinedTextField(
                        value = stuPhoneDraft,
                        onValueChange = { stuPhoneDraft = it },
                        label = { Text("Student Phone Number (Optional for login)") },
                        placeholder = { Text("03001234567") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = stuGuardianNameDraft,
                        onValueChange = { stuGuardianNameDraft = it },
                        label = { Text("Parent Name") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = stuGuardianPhoneDraft,
                        onValueChange = { stuGuardianPhoneDraft = it },
                        label = { Text("Parent Phone Number (Use for login)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = stuMonthlyFeeDraft,
                        onValueChange = {
                            stuMonthlyFeeDraft = it.filter { ch -> ch.isDigit() || ch == '.' }
                            stuFeeAutoFilled = false
                        },
                        label = { Text("Monthly Fee (Rs)") },
                        supportingText = if (stuFeeAutoFilled && stuMonthlyFeeDraft.isNotBlank()) {
                            { Text("Pre-filled from previous student in this section", color = ForestGreen) }
                        } else null,
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            },
            confirmButton = {
                Button(
                    enabled = stuNameDraft.isNotBlank() && stuClassIdDraft.isNotBlank(),
                    onClick = {
                        val pickedCls = currentBundle.classes.find { it.id == stuClassIdDraft }
                        val stuId = editingStudentId ?: "stu-${System.currentTimeMillis()}"
                        val parsedFee = stuMonthlyFeeDraft.toDoubleOrNull()?.takeIf { it > 0.0 }
                            ?: getSavedDefaultFeeForClass(pickedCls?.id, pickedCls?.gradeLevel ?: stuGradeDraft)
                            ?: getDefaultStudentFeeForClass(pickedCls?.gradeLevel ?: stuGradeDraft)
                        val existingAdmissionNo = editingStudentId
                            ?.let { sid -> currentBundle.students.find { it.id == sid }?.admissionNo }
                            ?.trim()
                            ?.takeIf { it.matches(Regex("^\\d+$")) }
                        val resolvedAdmissionNo = existingAdmissionNo
                            ?: generateNextNumericAdmissionNo(currentBundle.students, editingStudentId)
                        val payload = mutableMapOf<String, Any?>(
                            "id" to stuId,
                            "admissionNo" to resolvedAdmissionNo,
                            "fullName" to stuNameDraft.trim(),
                            "classId" to stuClassIdDraft,
                            "section" to (pickedCls?.section ?: "A"),
                            "rollNo" to stuRollDraft.trim().ifBlank {
                                getNextSectionRollNo(currentBundle.students, stuClassIdDraft, editingStudentId)
                            },
                            "bloodGroup" to stuBloodGroupDraft.ifBlank { "Not Set" },
                            "phone" to stuPhoneDraft.trim(),
                            "guardianName" to stuGuardianNameDraft.trim().ifBlank { "Parent" },
                            "guardianPhone" to stuGuardianPhoneDraft.trim(),
                            "monthlyFee" to parsedFee,
                            "photoUrl" to stuPhotoUrlDraft.trim(),
                            "photoKey" to stuPhotoKeyDraft.trim(),
                            "status" to "active"
                        )
                        val cb = onStudentCreatedCallback
                        onStudentCreatedCallback = null
                        showStudentDialog = false
                        requestConfirmation(
                            title = "Save Student Profile?",
                            message = "Save details for \"${stuNameDraft.trim()}\" in ${pickedCls?.name ?: "selected section"}?",
                            type = "UPSERT_STUDENT",
                            payload = payload,
                            notice = "Student saved.",
                            onConfirmed = { cb?.invoke(stuId) }
                        )
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = ForestGreen)
                ) { Text("Save", color = WarmCream) }
            },
            dismissButton = {
                TextButton(onClick = {
                    showStudentDialog = false
                    onStudentCreatedCallback = null
                }) { Text("Cancel") }
            }
        )
    }

    if (showSectionDialog) {
        var secTeacherDropdownExpanded by remember { mutableStateOf(false) }
        var secGradeDropdownExpanded by remember { mutableStateOf(false) }
        val selectedTeacherLabel = currentBundle.teachers.find { it.id == clsTeacherIdDraft }?.fullName ?: "Unassigned"
        EduNexPopupDialog(
            onDismissRequest = {
                showSectionDialog = false
                onSectionCreatedCallback = null
            },
            title = {
                Text(
                    when {
                        editingSectionId != null -> "Edit Section"
                        clsGradeDraft.isNotBlank() -> "Add Section to $clsGradeDraft"
                        else -> "Add Section"
                    }
                )
            },
            text = {
                Column(
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Box(modifier = Modifier.fillMaxWidth()) {
                        OutlinedTextField(
                            value = clsGradeDraft,
                            onValueChange = {},
                            readOnly = true,
                            label = { Text("Class") },
                            placeholder = { Text("Select or + Add Class") },
                            trailingIcon = { Icon(Icons.Default.ArrowDropDown, contentDescription = "Select Class") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                        Box(
                            modifier = Modifier
                                .matchParentSize()
                                .clickable(enabled = allClassLabels.isNotEmpty() || isAdmin) {
                                    secGradeDropdownExpanded = true
                                }
                        )
                        DropdownMenu(
                            expanded = secGradeDropdownExpanded,
                            onDismissRequest = { secGradeDropdownExpanded = false }
                        ) {
                            allClassLabels.forEach { g ->
                                DropdownMenuItem(
                                    text = { Text(g) },
                                    onClick = {
                                        secGradeDropdownExpanded = false
                                        clsGradeDraft = g
                                        if (!clsDisplayNameManual) {
                                            val s = clsSectionDraft.trim()
                                            clsDisplayNameDraft = if (g.isNotBlank() && s.isNotBlank()) "$g - $s" else ""
                                        }
                                    }
                                )
                            }
                            if (isAdmin) {
                                DropdownMenuItem(
                                    text = { Text("+ Add Class", color = ForestGreen, fontWeight = FontWeight.SemiBold) },
                                    onClick = {
                                        secGradeDropdownExpanded = false
                                        selectedClassPresets = emptySet()
                                        manualClassDraft = ""
                                        onClassCreatedCallback = { newGrade ->
                                            clsGradeDraft = newGrade
                                            if (!clsDisplayNameManual) {
                                                val s = clsSectionDraft.trim()
                                                clsDisplayNameDraft = if (newGrade.isNotBlank() && s.isNotBlank()) "$newGrade - $s" else ""
                                            }
                                        }
                                        showAddClassOnlyDialog = true
                                    }
                                )
                            }
                        }
                    }
                    OutlinedTextField(
                        value = clsSectionDraft,
                        onValueChange = { nextSec ->
                            clsSectionDraft = nextSec
                            if (!clsDisplayNameManual) {
                                val g = clsGradeDraft.trim()
                                val s = nextSec.trim()
                                clsDisplayNameDraft = if (g.isNotBlank() && s.isNotBlank()) "$g - $s" else ""
                            }
                        },
                        label = { Text("Section Name (e.g. FSc, A, Morning)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = clsDisplayNameDraft,
                        onValueChange = { nextName ->
                            clsDisplayNameDraft = nextName
                            val g = clsGradeDraft.trim()
                            val s = clsSectionDraft.trim()
                            val autoLabel = if (g.isNotBlank() && s.isNotBlank()) "$g - $s" else ""
                            clsDisplayNameManual = nextName.trim().isNotBlank() && nextName.trim() != autoLabel
                        },
                        label = { Text("Section Display (Class - Section)") },
                        placeholder = {
                            val g = clsGradeDraft.trim().ifBlank { "Class 11" }
                            val s = clsSectionDraft.trim().ifBlank { "FSc" }
                            Text("$g - $s")
                        },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = clsRoomDraft,
                        onValueChange = { clsRoomDraft = it },
                        label = { Text("Room / Hall") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = clsYearDraft,
                        onValueChange = { clsYearDraft = it },
                        label = { Text("Year (e.g. 2026–2027)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )

                    Box(modifier = Modifier.fillMaxWidth()) {
                        OutlinedTextField(
                            value = selectedTeacherLabel,
                            onValueChange = {},
                            readOnly = true,
                            label = { Text("Class Incharge") },
                            trailingIcon = { Icon(Icons.Default.ArrowDropDown, contentDescription = "Select Class Incharge") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                        Box(
                            modifier = Modifier
                                .matchParentSize()
                                .clickable { secTeacherDropdownExpanded = true }
                        )
                        DropdownMenu(
                            expanded = secTeacherDropdownExpanded,
                            onDismissRequest = { secTeacherDropdownExpanded = false }
                        ) {
                            DropdownMenuItem(
                                text = { Text("Unassigned") },
                                onClick = {
                                    secTeacherDropdownExpanded = false
                                    clsTeacherIdDraft = ""
                                }
                            )
                            currentBundle.teachers.forEach { t ->
                                DropdownMenuItem(
                                    text = { Text("${t.fullName} · ${t.department}") },
                                    onClick = {
                                        secTeacherDropdownExpanded = false
                                        clsTeacherIdDraft = t.id
                                    }
                                )
                            }
                            if (isAdmin) {
                                DropdownMenuItem(
                                    text = { Text("+ Add Teacher", color = ForestGreen, fontWeight = FontWeight.SemiBold) },
                                    onClick = {
                                        secTeacherDropdownExpanded = false
                                        openTeacherEditor(null) { newId -> clsTeacherIdDraft = newId }
                                    }
                                )
                            }
                        }
                    }

                    Text("Section Subjects (${clsSubjectsDraft.size})", fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.labelLarge)
                    Text(
                        "Prefilled with Urdu & English. Tap a chip to remove or add any subject for this section.",
                        style = MaterialTheme.typography.bodySmall,
                        color = SlateMuted
                    )
                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        clsSubjectsDraft.forEach { sub ->
                            FilterChip(
                                selected = true,
                                onClick = {
                                    if (clsSubjectsDraft.size > 1) {
                                        clsSubjectsDraft = clsSubjectsDraft.filterNot { it.equals(sub, ignoreCase = true) }
                                    }
                                },
                                label = { Text(if (clsSubjectsDraft.size > 1) "$sub ×" else sub) }
                            )
                        }
                    }
                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        SUGGESTED_SUBJECTS.filterNot { sug -> clsSubjectsDraft.any { it.equals(sug, ignoreCase = true) } }.forEach { sug ->
                            FilterChip(
                                selected = false,
                                onClick = { clsSubjectsDraft = normalizeSubjectList(clsSubjectsDraft + sug) },
                                label = { Text("+ $sug") }
                            )
                        }
                    }
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedTextField(
                            value = clsCustomSubjectDraft,
                            onValueChange = { clsCustomSubjectDraft = it },
                            label = { Text("Custom Subject") },
                            singleLine = true,
                            modifier = Modifier.weight(1f)
                        )
                        Button(
                            enabled = clsCustomSubjectDraft.trim().isNotBlank(),
                            onClick = {
                                clsSubjectsDraft = normalizeSubjectList(clsSubjectsDraft + clsCustomSubjectDraft)
                                clsCustomSubjectDraft = ""
                            },
                            colors = ButtonDefaults.buttonColors(containerColor = ForestGreen)
                        ) { Text("Add", color = WarmCream) }
                    }
                }
            },
            confirmButton = {
                val finalSubjects = normalizeSubjectList(clsSubjectsDraft).ifEmpty { DEFAULT_SECTION_SUBJECTS }
                Button(
                    enabled = clsGradeDraft.isNotBlank() && clsSectionDraft.isNotBlank(),
                    onClick = {
                        val grade = clsGradeDraft.trim()
                        val sec = clsSectionDraft.trim()
                        val displayName = clsDisplayNameDraft.trim().ifBlank { "$grade - $sec" }
                        val secId = editingSectionId ?: "cls-${System.currentTimeMillis()}"
                        val payload = mutableMapOf<String, Any?>(
                            "id" to secId,
                            "gradeLevel" to grade,
                            "section" to sec,
                            "name" to displayName,
                            "room" to clsRoomDraft.trim(),
                            "academicYear" to clsYearDraft.trim().ifBlank { defaultClassYearNow() },
                            "classTeacherId" to clsTeacherIdDraft,
                            "subjects" to finalSubjects
                        )
                        val cb = onSectionCreatedCallback
                        onSectionCreatedCallback = null
                        showSectionDialog = false
                        requestConfirmation(
                            title = if (editingSectionId != null) "Save Section?" else "Add Section?",
                            message = "Save \"$displayName\" with ${finalSubjects.joinToString(", ")}?",
                            type = "UPSERT_CLASS",
                            payload = payload,
                            notice = "Section saved.",
                            onConfirmed = { cb?.invoke(secId) }
                        )
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = ForestGreen)
                ) { Text("Save Section", color = WarmCream) }
            },
            dismissButton = {
                TextButton(onClick = {
                    showSectionDialog = false
                    onSectionCreatedCallback = null
                }) { Text("Cancel") }
            }
        )
    }

    if (showAddClassOnlyDialog) {
        val existingLower = allClassLabels.map { it.lowercase() }.toSet()
        EduNexPopupDialog(
            onDismissRequest = {
                showAddClassOnlyDialog = false
                onClassCreatedCallback = null
            },
            title = { Text("Add Class") },
            text = {
                Column(
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text(
                        "Pick Early Years, numbered classes, or type a custom class name. Sections are added separately inside each class.",
                        style = MaterialTheme.typography.bodySmall,
                        color = SlateMuted
                    )
                    Text("Early Years (PG / Nursery / Prep)", fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.labelLarge)
                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        EARLY_YEARS_CLASS_OPTIONS.forEach { preset ->
                            val already = existingLower.contains(preset.lowercase())
                            val picked = selectedClassPresets.any { it.equals(preset, ignoreCase = true) }
                            FilterChip(
                                selected = picked || already,
                                enabled = !already,
                                onClick = {
                                    selectedClassPresets = if (picked) {
                                        selectedClassPresets.filterNot { it.equals(preset, ignoreCase = true) }.toSet()
                                    } else {
                                        selectedClassPresets + preset
                                    }
                                },
                                label = { Text(if (already) "$preset ✓" else preset) }
                            )
                        }
                    }

                    Text("Numbered Classes (Class 1 – Class 12)", fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.labelLarge)
                    NUMBERED_CLASS_OPTIONS.chunked(3).forEach { rowItems ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            rowItems.forEach { preset ->
                                val already = existingLower.contains(preset.lowercase())
                                val picked = selectedClassPresets.any { it.equals(preset, ignoreCase = true) }
                                FilterChip(
                                    selected = picked || already,
                                    enabled = !already,
                                    onClick = {
                                        selectedClassPresets = if (picked) {
                                            selectedClassPresets.filterNot { it.equals(preset, ignoreCase = true) }.toSet()
                                        } else {
                                            selectedClassPresets + preset
                                        }
                                    },
                                    label = { Text(if (already) "$preset ✓" else preset, maxLines = 1) },
                                    modifier = Modifier.weight(1f)
                                )
                            }
                        }
                    }

                    Text("Add Manually", fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.labelLarge)
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedTextField(
                            value = manualClassDraft,
                            onValueChange = { manualClassDraft = it },
                            label = { Text("Custom class (e.g. O-Level 1)") },
                            singleLine = true,
                            modifier = Modifier.weight(1f)
                        )
                        Button(
                            enabled = manualClassDraft.trim().isNotBlank(),
                            onClick = {
                                val cleaned = manualClassDraft.trim().take(40)
                                val already = existingLower.contains(cleaned.lowercase()) ||
                                    selectedClassPresets.any { it.equals(cleaned, ignoreCase = true) }
                                if (!already) {
                                    selectedClassPresets = selectedClassPresets + cleaned
                                }
                                manualClassDraft = ""
                            },
                            colors = ButtonDefaults.buttonColors(containerColor = ForestGreen)
                        ) {
                            Text("Add", color = WarmCream)
                        }
                    }

                    if (selectedClassPresets.isNotEmpty()) {
                        Text("Selected to Add (${selectedClassPresets.size})", fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.labelLarge)
                        Row(
                            modifier = Modifier.horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            sortClassLabels(selectedClassPresets.toList()).forEach { item ->
                                FilterChip(
                                    selected = true,
                                    onClick = {
                                        selectedClassPresets = selectedClassPresets.filterNot { it.equals(item, ignoreCase = true) }.toSet()
                                    },
                                    label = { Text("$item ×") }
                                )
                            }
                        }
                    }
                }
            },
            confirmButton = {
                val pending = buildList {
                    addAll(selectedClassPresets)
                    val typed = manualClassDraft.trim().take(40)
                    if (typed.isNotBlank()) add(typed)
                }.filterNot { existingLower.contains(it.lowercase()) }.distinctBy { it.lowercase() }
                Button(
                    enabled = pending.isNotEmpty(),
                    onClick = {
                        val merged = mergeClassLabels(
                            currentBundle.institute.classCatalog + pending,
                            currentBundle.classes
                        )
                        val firstAdded = pending.firstOrNull()
                        val cb = onClassCreatedCallback
                        onClassCreatedCallback = null
                        showAddClassOnlyDialog = false
                        requestConfirmation(
                            title = "Add Class${if (pending.size > 1) "es" else ""}?",
                            message = "Add ${pending.joinToString(", ")} to campus? You can add sections separately inside each class.",
                            type = "UPDATE_INSTITUTE",
                            payload = mapOf("classCatalog" to merged),
                            notice = "Class${if (pending.size > 1) "es" else ""} added.",
                            onConfirmed = { firstAdded?.let { cb?.invoke(it) } }
                        )
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = ForestGreen)
                ) { Text("Save Class${if (pending.size > 1) "es" else ""}", color = WarmCream) }
            },
            dismissButton = {
                TextButton(onClick = {
                    showAddClassOnlyDialog = false
                    onClassCreatedCallback = null
                }) { Text("Cancel") }
            }
        )
    }

    if (showTeacherDialog) {
        val editingTeacher = editingTeacherId?.let { id -> currentBundle.teachers.find { it.id == id } }
        val pwAlreadySet = editingTeacherId?.let { id -> isPasswordAlreadySet(currentBundle, "teacher:$id") } == true
        val previewSalary = (tchSalaryDraft.toDoubleOrNull() ?: 50000.0) +
            (editingTeacher?.allowances ?: 0.0) -
            (editingTeacher?.deductions ?: 0.0)
        val previewTempPw = buildTeacherTempPassword(previewSalary, tchNameDraft)

        EduNexPopupDialog(
            onDismissRequest = {
                showTeacherDialog = false
                onTeacherCreatedCallback = null
            },
            title = { Text(if (editingTeacherId != null) "Edit Teacher" else "Add Teacher") },
            text = {
                Column(
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedTextField(
                        value = tchNameDraft,
                        onValueChange = { tchNameDraft = it },
                        label = { Text("Teacher Full Name") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = tchPhoneDraft,
                        onValueChange = { tchPhoneDraft = it },
                        label = { Text("Teacher Phone Number (Use for login)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(
                            value = tchDeptDraft,
                            onValueChange = { tchDeptDraft = it },
                            label = { Text("Department") },
                            singleLine = true,
                            modifier = Modifier.weight(1.2f)
                        )
                        OutlinedTextField(
                            value = tchSalaryDraft,
                            onValueChange = { tchSalaryDraft = it },
                            label = { Text("Base Salary (Rs)") },
                            singleLine = true,
                            modifier = Modifier.weight(1f)
                        )
                    }

                    if (pwAlreadySet) {
                        Text(
                            "Login Credential: Password set",
                            style = MaterialTheme.typography.labelMedium,
                            color = ForestGreen,
                            fontWeight = FontWeight.SemiBold
                        )
                    } else if (tchNameDraft.isNotBlank()) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Text(
                                "Temporary Password: $previewTempPw",
                                style = MaterialTheme.typography.labelMedium,
                                color = SlateMuted,
                                modifier = Modifier.weight(1f)
                            )
                            IconButton(
                                onClick = { copyTempPassword(previewTempPw) },
                                modifier = Modifier.size(28.dp)
                            ) {
                                Icon(Icons.Default.ContentCopy, contentDescription = "Copy temp password", tint = ForestGreen)
                            }
                        }
                    }

                    Text("Teaching Subjects (${tchSubjectsDraft.size})", fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.labelLarge)
                    Text(
                        "Pick from subjects configured across your classes or add a custom subject.",
                        style = MaterialTheme.typography.bodySmall,
                        color = SlateMuted
                    )
                    if (allClassSubjectsPool.isNotEmpty()) {
                        Row(
                            modifier = Modifier.horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            allClassSubjectsPool.forEach { sub ->
                                val picked = tchSubjectsDraft.any { it.equals(sub, ignoreCase = true) }
                                FilterChip(
                                    selected = picked,
                                    onClick = {
                                        tchSubjectsDraft = if (picked) {
                                            tchSubjectsDraft.filterNot { it.equals(sub, ignoreCase = true) }
                                        } else {
                                            normalizeSubjectList(tchSubjectsDraft + sub)
                                        }
                                    },
                                    label = { Text(if (picked) "$sub ✓" else sub) }
                                )
                            }
                        }
                    }
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedTextField(
                            value = tchCustomSubjectDraft,
                            onValueChange = { tchCustomSubjectDraft = it },
                            label = { Text("Custom Subject") },
                            singleLine = true,
                            modifier = Modifier.weight(1f)
                        )
                        Button(
                            enabled = tchCustomSubjectDraft.trim().isNotBlank(),
                            onClick = {
                                tchSubjectsDraft = normalizeSubjectList(tchSubjectsDraft + tchCustomSubjectDraft)
                                tchCustomSubjectDraft = ""
                            },
                            colors = ButtonDefaults.buttonColors(containerColor = ForestGreen)
                        ) { Text("Add", color = WarmCream) }
                    }

                    Text(
                        "Assign Class Incharge (${tchClassTeacherSectionIdsDraft.size} sections)",
                        fontWeight = FontWeight.SemiBold,
                        style = MaterialTheme.typography.labelLarge
                    )
                    Text(
                        "Class incharge manages only their assigned class students. Other teachers can manage homework, tests, and grades only (no student cards).",
                        style = MaterialTheme.typography.bodySmall,
                        color = SlateMuted
                    )
                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        currentBundle.classes.forEach { sec ->
                            val picked = tchClassTeacherSectionIdsDraft.contains(sec.id)
                            FilterChip(
                                selected = picked,
                                onClick = {
                                    tchClassTeacherSectionIdsDraft = if (picked) {
                                        tchClassTeacherSectionIdsDraft.filterNot { it == sec.id }
                                    } else {
                                        tchClassTeacherSectionIdsDraft + sec.id
                                    }
                                },
                                label = { Text(if (picked) "${sec.name} ✓" else sec.name) }
                            )
                        }
                        if (isAdmin) {
                            FilterChip(
                                selected = false,
                                onClick = {
                                    openSectionCreator(allClassLabels.firstOrNull().orEmpty()) { newSecId ->
                                        if (!tchClassTeacherSectionIdsDraft.contains(newSecId)) {
                                            tchClassTeacherSectionIdsDraft = tchClassTeacherSectionIdsDraft + newSecId
                                        }
                                    }
                                },
                                label = { Text("+ Add Section", color = ForestGreen, fontWeight = FontWeight.SemiBold) }
                            )
                        }
                    }
                }
            },
            confirmButton = {
                Button(
                    enabled = tchNameDraft.isNotBlank() && tchPhoneDraft.isNotBlank(),
                    onClick = {
                        val tchId = editingTeacherId ?: "tch-${System.currentTimeMillis()}"
                        val normalizedSubs = normalizeSubjectList(tchSubjectsDraft)
                        val payload = mutableMapOf<String, Any?>(
                            "id" to tchId,
                            "fullName" to tchNameDraft.trim(),
                            "phone" to tchPhoneDraft.trim(),
                            "department" to tchDeptDraft.trim(),
                            "baseSalary" to (tchSalaryDraft.toDoubleOrNull() ?: 50000.0),
                            "subjects" to normalizedSubs,
                            "classTeacherSectionIds" to tchClassTeacherSectionIdsDraft
                        )
                        val cb = onTeacherCreatedCallback
                        onTeacherCreatedCallback = null
                        showTeacherDialog = false
                        requestConfirmation(
                            title = "Save Teacher?",
                            message = "Save faculty profile for \"${tchNameDraft.trim()}\"?",
                            type = "UPSERT_TEACHER",
                            payload = payload,
                            notice = "Faculty saved.",
                            onConfirmed = { cb?.invoke(tchId) }
                        )
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = ForestGreen)
                ) { Text("Save", color = WarmCream) }
            },
            dismissButton = {
                TextButton(onClick = {
                    showTeacherDialog = false
                    onTeacherCreatedCallback = null
                }) { Text("Cancel") }
            }
        )
    }

    // Confirm Save / Delete Dialog (declared last so it always renders above any active form dialog)
    pendingConfirm?.let { conf ->
        EduNexPopupDialog(
            onDismissRequest = { pendingConfirm = null },
            title = { Text(conf.title, fontWeight = FontWeight.SemiBold) },
            text = { Text(conf.message, style = MaterialTheme.typography.bodyMedium) },
            confirmButton = {
                Button(
                    onClick = {
                        val action = conf
                        pendingConfirm = null
                        commitConfirmedMutation(action)
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = if (conf.isDestructive) MaterialTheme.colorScheme.error else ForestGreen
                    )
                ) {
                    Text(conf.confirmLabel, color = WarmCream)
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingConfirm = null }) { Text("Cancel") }
            }
        )
    }

    // ==================== PROMOTE DIALOG (STUDENTS / SECTIONS / CLASSES) ====================
    if (showPromoteDialog && isAdmin) {
        val catalogLabels = mergeClassLabels(currentBundle.institute.classCatalog, currentBundle.classes)
        var stuTargetGradeExp by remember { mutableStateOf(false) }
        var stuTargetSecExp by remember { mutableStateOf(false) }
        var secTargetGradeExp by remember { mutableStateOf(false) }
        var mergeTargetSecExp by remember { mutableStateOf(false) }

        val stuTargetSections = currentBundle.classes.filter {
            promoteTargetGrade.isBlank() || it.gradeLevel.equals(promoteTargetGrade, ignoreCase = true)
        }
        val activeStuTargetSec = currentBundle.classes.find { it.id == promoteTargetSectionId }
        val activeMergeTargetSec = currentBundle.classes.find { it.id == promoteMergeTargetId }

        val promoteCanSubmit = when (promoteTab) {
            "students" -> promoteSelectedStudentIds.isNotEmpty() && activeStuTargetSec != null
            "sections" -> promoteSelectedSectionIds.isNotEmpty() && (
                (promoteSecMode == "move" && promoteTargetGrade.isNotBlank()) ||
                    (promoteSecMode == "merge" && activeMergeTargetSec != null && !promoteSelectedSectionIds.contains(activeMergeTargetSec.id))
                )
            else -> promoteSelectedGrades.isNotEmpty() && (
                promoteSelectedGrades.any { g ->
                    val tgt = promoteClassTargets[g]?.trim().orEmpty()
                    tgt.isNotBlank() && !tgt.equals(g, ignoreCase = true)
                } || promoteTargetYear.isNotBlank()
                )
        }

        EduNexPopupDialog(
            onDismissRequest = { showPromoteDialog = false },
            title = { Text("Promote Students, Sections & Classes") },
            text = {
                Column(
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        listOf(
                            "students" to "Students (${promoteSelectedStudentIds.size})",
                            "sections" to "Sections (${promoteSelectedSectionIds.size})",
                            "classes" to "Classes (${promoteSelectedGrades.size})"
                        ).forEach { (key, label) ->
                            FilterChip(
                                selected = promoteTab == key,
                                onClick = { promoteTab = key },
                                label = { Text(label) }
                            )
                        }
                    }

                    if (promoteTab == "students") {
                        val allStuSorted = sortStudentsByClassAndRoll(currentBundle.students, currentBundle.classes)
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text("Select Students", fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.labelLarge)
                            TextButton(onClick = {
                                promoteSelectedStudentIds = if (promoteSelectedStudentIds.size == allStuSorted.size) {
                                    emptySet()
                                } else {
                                    allStuSorted.map { it.id }.toSet()
                                }
                            }) {
                                Text(if (promoteSelectedStudentIds.size == allStuSorted.size && allStuSorted.isNotEmpty()) "Clear All" else "Select All")
                            }
                        }
                        Box(modifier = Modifier.fillMaxWidth()) {
                            OutlinedTextField(
                                value = promoteTargetGrade.ifBlank { "Select Target Class" },
                                onValueChange = {},
                                readOnly = true,
                                label = { Text("Target Class") },
                                trailingIcon = { Icon(Icons.Default.ArrowDropDown, contentDescription = null) },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth()
                            )
                            Box(Modifier.matchParentSize().clickable { stuTargetGradeExp = true })
                            DropdownMenu(expanded = stuTargetGradeExp, onDismissRequest = { stuTargetGradeExp = false }) {
                                catalogLabels.forEach { g ->
                                    DropdownMenuItem(
                                        text = { Text(g) },
                                        onClick = {
                                            stuTargetGradeExp = false
                                            promoteTargetGrade = g
                                            val firstSec = currentBundle.classes.firstOrNull { it.gradeLevel.equals(g, ignoreCase = true) }
                                            promoteTargetSectionId = firstSec?.id.orEmpty()
                                            if (!firstSec?.academicYear.isNullOrBlank()) promoteTargetYear = firstSec!!.academicYear
                                        }
                                    )
                                }
                                DropdownMenuItem(
                                    text = { Text("+ Add Class", color = ForestGreen, fontWeight = FontWeight.SemiBold) },
                                    onClick = {
                                        stuTargetGradeExp = false
                                        onClassCreatedCallback = { created ->
                                            promoteTargetGrade = created
                                            promoteTargetSectionId = ""
                                        }
                                        selectedClassPresets = emptySet()
                                        manualClassDraft = ""
                                        showAddClassOnlyDialog = true
                                    }
                                )
                            }
                        }
                        Box(modifier = Modifier.fillMaxWidth()) {
                            OutlinedTextField(
                                value = activeStuTargetSec?.name ?: "Select Target Section",
                                onValueChange = {},
                                readOnly = true,
                                label = { Text("Target Section") },
                                trailingIcon = { Icon(Icons.Default.ArrowDropDown, contentDescription = null) },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth()
                            )
                            Box(Modifier.matchParentSize().clickable { stuTargetSecExp = true })
                            DropdownMenu(expanded = stuTargetSecExp, onDismissRequest = { stuTargetSecExp = false }) {
                                stuTargetSections.forEach { sec ->
                                    DropdownMenuItem(
                                        text = { Text("${sec.name}${if (sec.academicYear.isNotBlank()) " (${sec.academicYear})" else ""}") },
                                        onClick = {
                                            stuTargetSecExp = false
                                            promoteTargetSectionId = sec.id
                                            if (sec.academicYear.isNotBlank()) promoteTargetYear = sec.academicYear
                                        }
                                    )
                                }
                                if (promoteTargetGrade.isNotBlank()) {
                                    DropdownMenuItem(
                                        text = { Text("+ Add Section to $promoteTargetGrade", color = ForestGreen, fontWeight = FontWeight.SemiBold) },
                                        onClick = {
                                            stuTargetSecExp = false
                                            openSectionCreator(promoteTargetGrade) { newId -> promoteTargetSectionId = newId }
                                        }
                                    )
                                }
                            }
                        }
                        OutlinedTextField(
                            value = promoteTargetYear,
                            onValueChange = { promoteTargetYear = it },
                            label = { Text("Target Section Year (Optional)") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                        allStuSorted.take(40).forEach { stu ->
                            val clsLabel = currentBundle.classes.find { it.id == stu.classId }?.name ?: stu.section
                            val checked = promoteSelectedStudentIds.contains(stu.id)
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable {
                                        promoteSelectedStudentIds = if (checked) promoteSelectedStudentIds - stu.id else promoteSelectedStudentIds + stu.id
                                    }
                                    .padding(vertical = 2.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Checkbox(
                                    checked = checked,
                                    onCheckedChange = {
                                        promoteSelectedStudentIds = if (checked) promoteSelectedStudentIds - stu.id else promoteSelectedStudentIds + stu.id
                                    }
                                )
                                Column(Modifier.weight(1f)) {
                                    Text(stu.fullName, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.SemiBold)
                                    Text("$clsLabel · Roll ${stu.rollNo}", style = MaterialTheme.typography.labelSmall, color = SlateMuted)
                                }
                            }
                        }
                    } else if (promoteTab == "sections") {
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            FilterChip(
                                selected = promoteSecMode == "move",
                                onClick = { promoteSecMode = "move" },
                                label = { Text("Move to Class/Year") }
                            )
                            FilterChip(
                                selected = promoteSecMode == "merge",
                                onClick = { promoteSecMode = "merge" },
                                label = { Text("Merge Students Into") }
                            )
                        }
                        if (promoteSecMode == "move") {
                            Box(modifier = Modifier.fillMaxWidth()) {
                                OutlinedTextField(
                                    value = promoteTargetGrade.ifBlank { "Select Target Class" },
                                    onValueChange = {},
                                    readOnly = true,
                                    label = { Text("Target Class") },
                                    trailingIcon = { Icon(Icons.Default.ArrowDropDown, contentDescription = null) },
                                    singleLine = true,
                                    modifier = Modifier.fillMaxWidth()
                                )
                                Box(Modifier.matchParentSize().clickable { secTargetGradeExp = true })
                                DropdownMenu(expanded = secTargetGradeExp, onDismissRequest = { secTargetGradeExp = false }) {
                                    catalogLabels.forEach { g ->
                                        DropdownMenuItem(
                                            text = { Text(g) },
                                            onClick = {
                                                secTargetGradeExp = false
                                                promoteTargetGrade = g
                                            }
                                        )
                                    }
                                    DropdownMenuItem(
                                        text = { Text("+ Add Class", color = ForestGreen, fontWeight = FontWeight.SemiBold) },
                                        onClick = {
                                            secTargetGradeExp = false
                                            onClassCreatedCallback = { created -> promoteTargetGrade = created }
                                            selectedClassPresets = emptySet()
                                            manualClassDraft = ""
                                            showAddClassOnlyDialog = true
                                        }
                                    )
                                }
                            }
                            if (promoteSelectedSectionIds.size == 1) {
                                OutlinedTextField(
                                    value = promoteSecRename,
                                    onValueChange = { promoteSecRename = it },
                                    label = { Text("New Section Name (Optional)") },
                                    singleLine = true,
                                    modifier = Modifier.fillMaxWidth()
                                )
                            }
                            OutlinedTextField(
                                value = promoteTargetYear,
                                onValueChange = { promoteTargetYear = it },
                                label = { Text("Target Year (Optional)") },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth()
                            )
                        } else {
                            Box(modifier = Modifier.fillMaxWidth()) {
                                OutlinedTextField(
                                    value = activeMergeTargetSec?.name ?: "Select Destination Section",
                                    onValueChange = {},
                                    readOnly = true,
                                    label = { Text("Merge Students Into") },
                                    trailingIcon = { Icon(Icons.Default.ArrowDropDown, contentDescription = null) },
                                    singleLine = true,
                                    modifier = Modifier.fillMaxWidth()
                                )
                                Box(Modifier.matchParentSize().clickable { mergeTargetSecExp = true })
                                DropdownMenu(expanded = mergeTargetSecExp, onDismissRequest = { mergeTargetSecExp = false }) {
                                    currentBundle.classes.filterNot { promoteSelectedSectionIds.contains(it.id) }.forEach { sec ->
                                        DropdownMenuItem(
                                            text = { Text("${sec.name}${if (sec.academicYear.isNotBlank()) " (${sec.academicYear})" else ""}") },
                                            onClick = {
                                                mergeTargetSecExp = false
                                                promoteMergeTargetId = sec.id
                                            }
                                        )
                                    }
                                }
                            }
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text("Select Sections", fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.labelLarge)
                            TextButton(onClick = {
                                promoteSelectedSectionIds = if (promoteSelectedSectionIds.size == currentBundle.classes.size) {
                                    emptySet()
                                } else {
                                    currentBundle.classes.map { it.id }.toSet()
                                }
                            }) {
                                Text(if (promoteSelectedSectionIds.size == currentBundle.classes.size && currentBundle.classes.isNotEmpty()) "Clear All" else "Select All")
                            }
                        }
                        currentBundle.classes.forEach { sec ->
                            val checked = promoteSelectedSectionIds.contains(sec.id)
                            val stuCount = currentBundle.students.count { it.classId == sec.id }
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable {
                                        promoteSelectedSectionIds = if (checked) promoteSelectedSectionIds - sec.id else promoteSelectedSectionIds + sec.id
                                    }
                                    .padding(vertical = 2.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Checkbox(
                                    checked = checked,
                                    onCheckedChange = {
                                        promoteSelectedSectionIds = if (checked) promoteSelectedSectionIds - sec.id else promoteSelectedSectionIds + sec.id
                                    }
                                )
                                Column(Modifier.weight(1f)) {
                                    Text(sec.name, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.SemiBold)
                                    Text("${sec.academicYear.ifBlank { "No year" }} · $stuCount students", style = MaterialTheme.typography.labelSmall, color = SlateMuted)
                                }
                            }
                        }
                    } else {
                        OutlinedTextField(
                            value = promoteTargetYear,
                            onValueChange = { promoteTargetYear = it },
                            label = { Text("New Year for Selected Classes") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text("Select Classes", fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.labelLarge)
                            TextButton(onClick = {
                                promoteSelectedGrades = if (promoteSelectedGrades.size == catalogLabels.size) {
                                    emptySet()
                                } else {
                                    catalogLabels.toSet()
                                }
                            }) {
                                Text(if (promoteSelectedGrades.size == catalogLabels.size && catalogLabels.isNotEmpty()) "Clear All" else "Select All")
                            }
                        }
                        catalogLabels.forEach { g ->
                            val checked = promoteSelectedGrades.contains(g)
                            var rowMenuExp by remember(g) { mutableStateOf(false) }
                            val mappedTarget = promoteClassTargets[g] ?: suggestNextGrade(g, catalogLabels)
                            Row(
                                modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Checkbox(
                                    checked = checked,
                                    onCheckedChange = {
                                        promoteSelectedGrades = if (checked) promoteSelectedGrades - g else promoteSelectedGrades + g
                                    }
                                )
                                Text(g, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                                Box {
                                    OutlinedButton(onClick = { rowMenuExp = true }, contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp)) {
                                        Text("→ $mappedTarget", style = MaterialTheme.typography.labelSmall)
                                    }
                                    DropdownMenu(expanded = rowMenuExp, onDismissRequest = { rowMenuExp = false }) {
                                        val suggested = suggestNextGrade(g, catalogLabels)
                                        val opts = (listOf(g, suggested) + catalogLabels).distinctBy { it.lowercase() }
                                        opts.forEach { opt ->
                                            DropdownMenuItem(
                                                text = { Text(opt) },
                                                onClick = {
                                                    rowMenuExp = false
                                                    promoteClassTargets = promoteClassTargets + (g to opt)
                                                }
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            },
            confirmButton = {
                Button(
                    enabled = promoteCanSubmit,
                    onClick = {
                        val batch = mutableListOf<Pair<String, Map<String, Any?>>>()
                        var notice = "Promotion applied."
                        when (promoteTab) {
                            "students" -> {
                                val targetSec = activeStuTargetSec ?: return@Button
                                val staying = currentBundle.students.filter { it.classId == targetSec.id }
                                var nextNum = (staying.mapNotNull { it.rollNo.trim().toIntOrNull() }.maxOrNull() ?: 0) + 1
                                val moving = sortStudentsByRollNo(currentBundle.students.filter { promoteSelectedStudentIds.contains(it.id) && it.classId != targetSec.id })
                                moving.forEach { stu ->
                                    val roll = nextNum.toString().padStart(2, '0')
                                    nextNum++
                                    batch.add(
                                        "UPSERT_STUDENT" to mapOf(
                                            "id" to stu.id,
                                            "fullName" to stu.fullName,
                                            "admissionNo" to stu.admissionNo,
                                            "classId" to targetSec.id,
                                            "section" to targetSec.section,
                                            "rollNo" to roll,
                                            "phone" to stu.phone,
                                            "guardianName" to stu.guardianName,
                                            "guardianPhone" to stu.guardianPhone,
                                            "bloodGroup" to stu.bloodGroup,
                                            "monthlyFee" to stu.monthlyFee,
                                            "status" to stu.status
                                        )
                                    )
                                }
                                if (promoteTargetYear.isNotBlank() && promoteTargetYear.trim() != targetSec.academicYear) {
                                    batch.add(
                                        "UPSERT_CLASS" to mapOf(
                                            "id" to targetSec.id,
                                            "gradeLevel" to targetSec.gradeLevel,
                                            "section" to targetSec.section,
                                            "name" to targetSec.name,
                                            "room" to targetSec.room,
                                            "classTeacherId" to targetSec.classTeacherId,
                                            "subjects" to getEffectiveSectionSubjects(targetSec),
                                            "academicYear" to promoteTargetYear.trim()
                                        )
                                    )
                                }
                                notice = "Promoted ${moving.size} student${if (moving.size == 1) "" else "s"} to ${targetSec.name}."
                            }
                            "sections" -> {
                                if (promoteSecMode == "move") {
                                    val tgtGrade = promoteTargetGrade.trim()
                                    val chosen = currentBundle.classes.filter { promoteSelectedSectionIds.contains(it.id) }
                                    chosen.forEach { sec ->
                                        val nextSecLabel = if (chosen.size == 1 && promoteSecRename.isNotBlank()) promoteSecRename.trim() else sec.section
                                        val nextYear = promoteTargetYear.trim().ifBlank { sec.academicYear.ifBlank { defaultClassYearNow() } }
                                        batch.add(
                                            "UPSERT_CLASS" to mapOf(
                                                "id" to sec.id,
                                                "gradeLevel" to tgtGrade,
                                                "section" to nextSecLabel,
                                                "name" to "$tgtGrade - $nextSecLabel",
                                                "room" to sec.room,
                                                "classTeacherId" to sec.classTeacherId,
                                                "subjects" to getEffectiveSectionSubjects(sec),
                                                "academicYear" to nextYear
                                            )
                                        )
                                    }
                                    val mergedCat = mergeClassLabels(currentBundle.institute.classCatalog + tgtGrade, currentBundle.classes)
                                    batch.add("UPDATE_INSTITUTE" to mapOf("classCatalog" to mergedCat))
                                    notice = "Promoted ${chosen.size} section${if (chosen.size == 1) "" else "s"} to $tgtGrade."
                                } else {
                                    val dest = activeMergeTargetSec ?: return@Button
                                    val moving = sortStudentsByClassAndRoll(
                                        currentBundle.students.filter { promoteSelectedSectionIds.contains(it.classId) },
                                        currentBundle.classes
                                    )
                                    var nextNum = (currentBundle.students.filter { it.classId == dest.id }.mapNotNull { it.rollNo.trim().toIntOrNull() }.maxOrNull() ?: 0) + 1
                                    moving.forEach { stu ->
                                        val roll = nextNum.toString().padStart(2, '0')
                                        nextNum++
                                        batch.add(
                                            "UPSERT_STUDENT" to mapOf(
                                                "id" to stu.id,
                                                "fullName" to stu.fullName,
                                                "admissionNo" to stu.admissionNo,
                                                "classId" to dest.id,
                                                "section" to dest.section,
                                                "rollNo" to roll,
                                                "phone" to stu.phone,
                                                "guardianName" to stu.guardianName,
                                                "guardianPhone" to stu.guardianPhone,
                                                "bloodGroup" to stu.bloodGroup,
                                                "monthlyFee" to stu.monthlyFee,
                                                "status" to stu.status
                                            )
                                        )
                                    }
                                    notice = "Moved ${moving.size} student${if (moving.size == 1) "" else "s"} into ${dest.name}."
                                }
                            }
                            else -> {
                                val nextYearClean = promoteTargetYear.trim()
                                val targetMap = promoteSelectedGrades.associate { g ->
                                    g.lowercase() to (promoteClassTargets[g]?.trim().takeUnless { it.isNullOrBlank() } ?: g)
                                }
                                var updatedSections = 0
                                currentBundle.classes.forEach { sec ->
                                    val tgtGrade = targetMap[sec.gradeLevel.trim().lowercase()] ?: return@forEach
                                    val nextYr = nextYearClean.ifBlank { sec.academicYear.ifBlank { defaultClassYearNow() } }
                                    if (!tgtGrade.equals(sec.gradeLevel, ignoreCase = true) || nextYr != sec.academicYear) {
                                        batch.add(
                                            "UPSERT_CLASS" to mapOf(
                                                "id" to sec.id,
                                                "gradeLevel" to tgtGrade,
                                                "section" to sec.section,
                                                "name" to "$tgtGrade - ${sec.section}",
                                                "room" to sec.room,
                                                "classTeacherId" to sec.classTeacherId,
                                                "subjects" to getEffectiveSectionSubjects(sec),
                                                "academicYear" to nextYr
                                            )
                                        )
                                        updatedSections++
                                    }
                                }
                                val nextCat = mergeClassLabels(
                                    catalogLabels.map { g -> targetMap[g.lowercase()] ?: g } + targetMap.values,
                                    emptyList()
                                )
                                batch.add("UPDATE_INSTITUTE" to mapOf("classCatalog" to nextCat))
                                notice = "Promoted ${promoteSelectedGrades.size} class${if (promoteSelectedGrades.size == 1) "" else "es"} ($updatedSections section${if (updatedSections == 1) "" else "s"} updated)."
                            }
                        }
                        showPromoteDialog = false
                        selectedBulkStudentIds = emptySet()
                        commitBatchMutations(batch, notice)
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = ForestGreen)
                ) { Text("Promote Now", color = WarmCream) }
            },
            dismissButton = {
                TextButton(onClick = { showPromoteDialog = false }) { Text("Cancel") }
            }
        )
    }

    val noMainOverlayOpen = !showEndpointDialog &&
        pendingConfirm == null &&
        !showPasswordDialog &&
        !currentAuth.user.mustChangePassword &&
        !showAddClassOnlyDialog &&
        !showSectionDialog &&
        !showPromoteDialog &&
        settingsSection == null &&
        !showStudentDialog &&
        !showTeacherDialog &&
        noteTargetStudent == null &&
        !showGradeDialog &&
        !showClassTestDialog &&
        !showHomeworkDialog &&
        !showFeeDialog &&
        payTargetInvoice == null &&
        !showEventDialog &&
        !showNoticeDialog &&
        overviewStudentId == null &&
        overviewTeacherId == null &&
        !showPendingSyncDialog

    fun goBackFromMain() {
        when {
            activeTab == 4 && managingSectionId != null -> managingSectionId = null
            activeTab == 4 && openedClassGrade != null -> openedClassGrade = null
            activeTab == 4 && isAdmin && campusSubTab != 0 -> campusSubTab = 0
            activeTab == 3 && moreSubTab != 0 -> moreSubTab = 0
            tabHistory.isNotEmpty() -> {
                val prev = tabHistory.last()
                tabHistory = tabHistory.dropLast(1)
                activeTab = prev
                repo.saveTab(prev)
            }
            activeTab != 0 -> {
                activeTab = 0
                repo.saveTab(0)
            }
        }
    }

    BackHandler(enabled = noMainOverlayOpen && (tabHistory.isNotEmpty() || activeTab != 0)) {
        goBackFromMain()
    }

    if (showPendingSyncDialog) {
        val queuedItems = repo.getPendingQueue(currentAuth.user.instituteId, currentAuth.user.id)
        EduNexPopupDialog(
            onDismissRequest = { showPendingSyncDialog = false },
            title = { Text("Pending Sync (${queuedItems.size})") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        "Changes are saved locally and auto-synced every 5 minutes.",
                        style = MaterialTheme.typography.bodySmall,
                        color = SlateMuted
                    )
                    if (queuedItems.isEmpty()) {
                        Text("All changes are synced.", style = MaterialTheme.typography.bodyMedium, color = ForestGreen)
                    } else {
                        queuedItems.take(12).forEach { item ->
                            val cleanType = item.type.lowercase().replace('_', ' ').replaceFirstChar { it.uppercase() }
                            Row(
                                modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(cleanType, style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
                            }
                        }
                        if (queuedItems.size > 12) {
                            Text(
                                "...and ${queuedItems.size - 12} more queued",
                                style = MaterialTheme.typography.labelSmall,
                                color = SlateMuted
                            )
                        }
                    }
                }
            },
            confirmButton = {
                Button(
                    enabled = !isSyncing,
                    onClick = {
                        showPendingSyncDialog = false
                        isSyncing = true
                        scope.launch {
                            try {
                                runCatching {
                                    repo.flushPending(currentAuth.token, currentAuth.user.instituteId, currentAuth.user.id)
                                }.onSuccess { (synced, remaining) ->
                                    if (synced != null) bundle = synced
                                    pendingCount = remaining
                                    Toast.makeText(context, if (remaining == 0) "All changes synced." else "$remaining change(s) still pending.", Toast.LENGTH_SHORT).show()
                                }.onFailure { err ->
                                    if (err is UnauthorizedException) handleUnauthorized()
                                    else Toast.makeText(context, err.message ?: "Offline — changes stay queued.", Toast.LENGTH_SHORT).show()
                                }
                            } finally {
                                isSyncing = false
                            }
                        }
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = ForestGreen)
                ) { Text(if (isSyncing) "Syncing..." else "Sync Now", color = WarmCream) }
            },
            dismissButton = {
                TextButton(onClick = { showPendingSyncDialog = false }) { Text("Close") }
            }
        )
    }

    overviewStudentId?.let { targetId ->
        val stu = currentBundle.students.find { it.id == targetId }
        if (stu != null) {
            val cls = currentBundle.classes.find { it.id == stu.classId }
            val holidayDates = currentBundle.calendarEvents
                .filter { it.category.equals("holiday", ignoreCase = true) }
                .map { it.date }
                .toSet()
            val attRecs = currentBundle.attendance.filter { it.studentId == stu.id }
            val workingAttRecs = attRecs.filter { rec ->
                val isSun = runCatching { LocalDate.parse(rec.date).dayOfWeek == java.time.DayOfWeek.SUNDAY }.getOrDefault(false)
                !isSun && rec.date !in holidayDates
            }
            val sundayHolidayCount = attRecs
                .map { it.date }
                .distinct()
                .count { dateStr ->
                    val isSun = runCatching { LocalDate.parse(dateStr).dayOfWeek == java.time.DayOfWeek.SUNDAY }.getOrDefault(false)
                    isSun || dateStr in holidayDates
                }
            val totalHolidayCount = max(holidayDates.size, sundayHolidayCount)
            val attended = workingAttRecs.count { it.status == "present" || it.status == "late" || it.status == "excused" }
            val attRate = if (workingAttRecs.isNotEmpty()) ((attended * 100.0) / workingAttRecs.size).roundToInt() else 100
            val stuGrades = currentBundle.grades.filter { it.studentId == stu.id }
            val avgPct = if (stuGrades.isNotEmpty()) stuGrades.map { it.percentage }.average().roundToInt() else 0
            val feeDue = currentBundle.fees.filter { it.studentId == stu.id }.sumOf { it.amountDue }
            val feePaid = currentBundle.fees.filter { it.studentId == stu.id }.sumOf { it.amountPaid }
            val balance = max(0.0, feeDue - feePaid).toInt()
            EduNexPopupDialog(
                onDismissRequest = { overviewStudentId = null },
                title = { Text(stu.fullName, fontWeight = FontWeight.Bold) },
                text = {
                    Column(
                        modifier = Modifier.verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text("${cls?.name ?: stu.section} · Roll #${stu.rollNo} · ${stu.admissionNo}", style = MaterialTheme.typography.bodySmall, color = SlateMuted)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                            Card(modifier = Modifier.weight(1f), colors = CardDefaults.cardColors(containerColor = ForestGreen.copy(alpha = 0.08f))) {
                                Column(Modifier.padding(8.dp)) {
                                    Text("Attendance", style = MaterialTheme.typography.labelSmall, color = SlateMuted)
                                    Text("$attRate%", fontWeight = FontWeight.Bold, color = ForestGreen)
                                }
                            }
                            Card(modifier = Modifier.weight(1f), colors = CardDefaults.cardColors(containerColor = ForestGreen.copy(alpha = 0.08f))) {
                                Column(Modifier.padding(8.dp)) {
                                    Text("Avg Score", style = MaterialTheme.typography.labelSmall, color = SlateMuted)
                                    Text(if (stuGrades.isNotEmpty()) "$avgPct%" else "—", fontWeight = FontWeight.Bold, color = SlateInk)
                                }
                            }
                            Card(modifier = Modifier.weight(1f), colors = CardDefaults.cardColors(containerColor = ForestGreen.copy(alpha = 0.08f))) {
                                Column(Modifier.padding(8.dp)) {
                                    Text("Balance", style = MaterialTheme.typography.labelSmall, color = SlateMuted)
                                    Text("Rs $balance", fontWeight = FontWeight.Bold, color = if (balance > 0) Color(0xFFB45309) else ForestGreen)
                                }
                            }
                        }
                        if (totalHolidayCount > 0) {
                            Text("Holidays counted & exempted: $totalHolidayCount", style = MaterialTheme.typography.bodySmall, color = ForestGreen)
                        }
                        Text("Student Phone: ${stu.phone.ifBlank { "—" }}", style = MaterialTheme.typography.bodySmall)
                        Text("Parent: ${stu.guardianName.ifBlank { "—" }} · ${stu.guardianPhone.ifBlank { "—" }}", style = MaterialTheme.typography.bodySmall)
                        Text("Blood Group: ${stu.bloodGroup.ifBlank { "Not Set" }}", style = MaterialTheme.typography.bodySmall)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                            if (canTeachOrAdmin) {
                                OutlinedButton(
                                    onClick = {
                                        PdfAndWhatsAppUtils.openWhatsAppNotification(
                                            context,
                                            stu.guardianPhone.ifBlank { stu.phone },
                                            "Update for ${stu.fullName}: Attendance $attRate%, Fee Balance Rs $balance."
                                        )
                                    },
                                    modifier = Modifier.weight(1f)
                                ) { Text("WhatsApp") }
                            }
                            OutlinedButton(
                                onClick = {
                                    val file = PdfAndWhatsAppUtils.exportReportCardPdf(
                                        context,
                                        currentBundle.institute,
                                        stu,
                                        stuGrades,
                                        designSettings = pdfDesignSettings,
                                        positionLabel = computeClassPositionForStudent(stu.id, stu.classId)
                                    )
                                    PdfAndWhatsAppUtils.shareReportCardPdf(context, file, stu.fullName)
                                },
                                modifier = Modifier.weight(1f)
                            ) { Text("Report PDF") }
                        }
                        if (isAdmin) {
                            Button(
                                onClick = {
                                    overviewStudentId = null
                                    openStudentEditor(stu)
                                },
                                colors = ButtonDefaults.buttonColors(containerColor = ForestGreen),
                                modifier = Modifier.fillMaxWidth()
                            ) { Text("Edit Student", color = WarmCream) }
                        }
                    }
                },
                confirmButton = {
                    TextButton(onClick = { overviewStudentId = null }) { Text("Close") }
                }
            )
        }
    }

    overviewTeacherId?.let { targetId ->
        val tch = currentBundle.teachers.find { it.id == targetId }
        if (tch != null) {
            val assigned = currentBundle.classes.filter { it.classTeacherId == tch.id }
            val netPay = max(0.0, tch.baseSalary + tch.allowances - tch.deductions).toInt()
            val gradedCount = currentBundle.grades.count { it.classId in assigned.map { s -> s.id } }
            val reachedStudents = currentBundle.students.count { s ->
                assigned.any { it.id == s.classId } ||
                    currentBundle.classes.any { c -> c.id == s.classId && c.subjects.any { sub -> tch.subjects.any { ts -> ts.equals(sub, ignoreCase = true) } } }
            }
            EduNexPopupDialog(
                onDismissRequest = { overviewTeacherId = null },
                title = { Text(tch.fullName, fontWeight = FontWeight.Bold) },
                text = {
                    Column(
                        modifier = Modifier.verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text("${tch.department} · ${tch.employeeNo}", style = MaterialTheme.typography.bodySmall, color = SlateMuted)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                            Card(modifier = Modifier.weight(1f), colors = CardDefaults.cardColors(containerColor = ForestGreen.copy(alpha = 0.08f))) {
                                Column(Modifier.padding(8.dp)) {
                                    Text("Students", style = MaterialTheme.typography.labelSmall, color = SlateMuted)
                                    Text("$reachedStudents", fontWeight = FontWeight.Bold, color = ForestGreen)
                                }
                            }
                            Card(modifier = Modifier.weight(1f), colors = CardDefaults.cardColors(containerColor = ForestGreen.copy(alpha = 0.08f))) {
                                Column(Modifier.padding(8.dp)) {
                                    Text("Subjects", style = MaterialTheme.typography.labelSmall, color = SlateMuted)
                                    Text("${tch.subjects.size}", fontWeight = FontWeight.Bold, color = SlateInk)
                                }
                            }
                            if (isAdmin) {
                                Card(modifier = Modifier.weight(1f), colors = CardDefaults.cardColors(containerColor = ForestGreen.copy(alpha = 0.08f))) {
                                    Column(Modifier.padding(8.dp)) {
                                        Text("Net Pay", style = MaterialTheme.typography.labelSmall, color = SlateMuted)
                                        Text("Rs $netPay", fontWeight = FontWeight.Bold, color = ForestGreen)
                                    }
                                }
                            }
                        }
                        Text("Phone: ${tch.phone.ifBlank { "—" }}", style = MaterialTheme.typography.bodySmall)
                        Text("Email: ${tch.email.ifBlank { "—" }}", style = MaterialTheme.typography.bodySmall)
                        Text("Subjects: ${tch.subjects.joinToString(", ").ifBlank { "None" }}", style = MaterialTheme.typography.bodySmall)
                        Text("Class Incharge Of: ${assigned.joinToString(", ") { it.name }.ifBlank { "None" }}", style = MaterialTheme.typography.bodySmall)
                        Text("Section Grades Logged: $gradedCount", style = MaterialTheme.typography.bodySmall)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                            if (canTeachOrAdmin) {
                                OutlinedButton(
                                    onClick = {
                                        PdfAndWhatsAppUtils.openWhatsAppNotification(
                                            context,
                                            tch.phone,
                                            "Hello ${tch.fullName}, message from ${currentBundle.institute.name}."
                                        )
                                    },
                                    modifier = Modifier.weight(1f)
                                ) { Text("WhatsApp") }
                            }
                            if (isAdmin) {
                                Button(
                                    onClick = {
                                        overviewTeacherId = null
                                        openTeacherEditor(tch)
                                    },
                                    colors = ButtonDefaults.buttonColors(containerColor = ForestGreen),
                                    modifier = Modifier.weight(1f)
                                ) { Text("Edit Teacher", color = WarmCream) }
                            }
                        }
                    }
                },
                confirmButton = {
                    TextButton(onClick = { overviewTeacherId = null }) { Text("Close") }
                }
            )
        }
    }

    // ==================== MAIN WORKSPACE SCAFFOLD ====================
    Scaffold(
        topBar = {
            TopAppBar(
                navigationIcon = {
                    val canGoBack = tabHistory.isNotEmpty() || activeTab != 0 ||
                        (activeTab == 4 && (managingSectionId != null || openedClassGrade != null || (isAdmin && campusSubTab != 0))) ||
                        (activeTab == 3 && moreSubTab != 0)
                    if (canGoBack) {
                        IconButton(onClick = { goBackFromMain() }) {
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back to previous", tint = SlateInk)
                        }
                    }
                },
                title = {
                    Column {
                        val isAdminRole = role.equals("admin", ignoreCase = true)
                        Text(
                            if (isAdminRole) currentBundle.institute.name else currentAuth.user.displayName,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1
                        )
                        val roleTitle = role.replaceFirstChar { it.uppercase() }
                        Text(
                            if (isAdminRole) "EduNex · $roleTitle" else "$roleTitle · ${currentBundle.institute.name}",
                            style = MaterialTheme.typography.labelSmall,
                            color = SlateMuted,
                            maxLines = 1
                        )
                    }
                },
                actions = {
                    if (pendingCount > 0) {
                        TextButton(onClick = { showPendingSyncDialog = true }) {
                            Text("Pending ($pendingCount)", color = ForestGreen, fontWeight = FontWeight.SemiBold)
                        }
                    }
                    IconButton(
                        enabled = !isSyncing,
                        onClick = {
                            isSyncing = true
                            scope.launch {
                                try {
                                    runCatching {
                                        repo.flushPending(currentAuth.token, currentAuth.user.instituteId, currentAuth.user.id)
                                    }.onSuccess { (synced, remaining) ->
                                        if (synced != null) bundle = synced
                                        pendingCount = remaining
                                        Toast.makeText(context, if (remaining == 0) "Synced." else "$remaining change(s) still pending.", Toast.LENGTH_SHORT).show()
                                    }.onFailure { err ->
                                        if (err is UnauthorizedException) {
                                            handleUnauthorized()
                                        } else {
                                            Toast.makeText(
                                                context,
                                                err.message ?: "Offline — changes stay pending safely.",
                                                Toast.LENGTH_SHORT
                                            ).show()
                                        }
                                    }
                                } finally {
                                    isSyncing = false
                                }
                            }
                        }
                    ) {
                        if (isSyncing) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(18.dp),
                                strokeWidth = 2.dp,
                                color = ForestGreen
                            )
                        } else {
                            Icon(Icons.Default.Sync, contentDescription = "Sync Now", tint = ForestGreen)
                        }
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = WarmCream)
            )
        },
        bottomBar = {
            NavigationBar(containerColor = MaterialTheme.colorScheme.surface) {
                val navItems = buildList {
                    add(Triple(0, "Overview", Icons.Default.Dashboard))
                    add(Triple(1, "Attend", Icons.Default.CheckCircle))
                    if (isAdmin || isClassIncharge || role == "parent" || role == "student") {
                        add(Triple(2, "Students", Icons.Default.School))
                    }
                    add(Triple(3, "Schedule", Icons.Default.CalendarMonth))
                    if (isAdmin || isClassIncharge) {
                        add(Triple(4, "Campus", Icons.Default.Apartment))
                    }
                }
                navItems.forEach { (idx, label, icon) ->
                    NavigationBarItem(
                        selected = activeTab == idx,
                        onClick = { navigateToTab(idx) },
                        icon = { Icon(icon, contentDescription = label) },
                        label = { Text(label) }
                    )
                }
            }
        },
        containerColor = WarmCream
    ) { padding ->
        val totalDistinctSubjects = remember(currentBundle.classes) {
            currentBundle.classes
                .flatMap { getEffectiveSectionSubjects(it) }
                .map { it.lowercase() }
                .toSet()
                .size
        }

        AnimatedContent(
            targetState = activeTab,
            transitionSpec = eduNexContentSpec(),
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
            label = "main_tab_transition"
        ) { currentTab ->
            when (currentTab) {
                // TAB 0: OVERVIEW (Daily Quick Actions + Today's Schedule + Announcements)
                0 -> LazyColumn(
                    modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                    contentPadding = PaddingValues(vertical = 16.dp)
                ) {
                    item {
                        Card(
                            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                            border = BorderStroke(1.dp, HairlineBorder),
                            shape = RoundedCornerShape(16.dp)
                        ) {
                            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                Text("Welcome, ${currentAuth.user.displayName}", fontWeight = FontWeight.Bold, color = SlateInk)
                                Text(
                                    "${allClassLabels.size} Classes · ${currentBundle.classes.size} Sections · $totalDistinctSubjects Subjects · ${currentBundle.students.size} Students",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = SlateMuted
                                )
                                Row(
                                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Button(
                                        onClick = { navigateToTab(1) },
                                        colors = ButtonDefaults.buttonColors(containerColor = ForestGreen)
                                    ) {
                                        Text(
                                            when {
                                                isAdmin -> "Daily Roll Call"
                                                isClassIncharge -> "Roll Call & My Att."
                                                role == "teacher" -> "My Attendance"
                                                else -> "Attendance"
                                            },
                                            color = WarmCream
                                        )
                                    }
                                    if (isAdmin || isClassIncharge || role == "parent" || role == "student") {
                                        OutlinedButton(onClick = { navigateToTab(2) }) {
                                            Text("Students")
                                        }
                                    }
                                    if (isAdmin || isClassIncharge) {
                                        OutlinedButton(onClick = {
                                            campusSubTab = 0
                                            navigateToTab(4)
                                        }) {
                                            Text("Classes")
                                        }
                                    }
                                    if (isAdmin) {
                                        OutlinedButton(onClick = {
                                            campusSubTab = 2
                                            navigateToTab(4)
                                        }) {
                                            Text("Teachers")
                                        }
                                    }
                                    OutlinedButton(onClick = {
                                        moreSubTab = 3
                                        navigateToTab(3)
                                    }) {
                                        Text("Grades & HW")
                                    }
                                    OutlinedButton(onClick = {
                                        moreSubTab = 0
                                        navigateToTab(3)
                                    }) {
                                        Text("Timetable")
                                    }
                                    if (isAdmin || isClassIncharge || role == "parent" || role == "student") {
                                        OutlinedButton(onClick = {
                                            moreSubTab = 2
                                            navigateToTab(3)
                                        }) {
                                            Text("Fees")
                                        }
                                    }
                                    if (isAdmin) {
                                        OutlinedButton(onClick = {
                                            noticeTitleDraft = ""
                                            noticeBodyDraft = ""
                                            showNoticeDialog = true
                                        }) {
                                            Text("Broadcast Notice")
                                        }
                                    }
                                    OutlinedButton(onClick = {
                                        currentPwDraft = ""
                                        newPwDraft = ""
                                        confirmPwDraft = ""
                                        showPasswordDialog = true
                                    }) {
                                        Text("Edit Password")
                                    }
                                    OutlinedButton(onClick = {
                                        scope.launch {
                                            repo.logout(currentAuth.token)
                                            auth = null
                                            bundle = null
                                            pendingCount = 0
                                        }
                                    }) {
                                        Text("Sign Out", color = Color(0xFFB91C1C))
                                    }
                                }
                            }
                        }
                    }

                    if (currentBundle.timetable.isNotEmpty()) {
                        item {
                            Text(
                                "Today's Timetable",
                                fontWeight = FontWeight.SemiBold,
                                color = SlateInk,
                                modifier = Modifier.padding(top = 4.dp)
                            )
                        }
                        items(currentBundle.timetable.take(3)) { slot ->
                            val cls = currentBundle.classes.find { it.id == slot.classId }
                            Card(
                                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                                border = BorderStroke(1.dp, HairlineBorder),
                                shape = RoundedCornerShape(14.dp)
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth().padding(14.dp),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column(Modifier.weight(1f)) {
                                        Text("${slot.subject} · P${slot.periodNumber}", fontWeight = FontWeight.SemiBold, color = SlateInk)
                                        Text("${cls?.name ?: "Class"} · ${slot.dayOfWeek}", style = MaterialTheme.typography.bodySmall, color = SlateMuted)
                                    }
                                    Text("${slot.startTime}–${slot.endTime}", fontWeight = FontWeight.Medium, color = ForestGreen)
                                }
                            }
                        }
                    }

                    item {
                        Text(
                            "Campus Announcements",
                            fontWeight = FontWeight.SemiBold,
                            color = SlateInk,
                            modifier = Modifier.padding(top = 4.dp)
                        )
                    }
                    if (currentBundle.announcements.isEmpty()) {
                        item {
                            Text("No announcements published yet.", style = MaterialTheme.typography.bodySmall, color = SlateMuted)
                        }
                    } else {
                        items(currentBundle.announcements) { ann ->
                            Card(
                                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                                border = BorderStroke(1.dp, HairlineBorder),
                                shape = RoundedCornerShape(14.dp)
                            ) {
                                Column(Modifier.padding(14.dp)) {
                                    Text(ann.title, fontWeight = FontWeight.SemiBold, color = SlateInk)
                                    Spacer(Modifier.height(4.dp))
                                    Text(ann.body, style = MaterialTheme.typography.bodySmall, color = SlateMuted)
                                }
                            }
                        }
                    }
                }

                // TAB 1: ATTENDANCE (No confirmation popup, 3-line Parent + Previous attendance, Add Note right before WhatsApp)
                1 -> LazyColumn(
                    modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                    contentPadding = PaddingValues(vertical = 16.dp)
                ) {
                    val today = LocalDate.now().toString()
                    val isTodaySunday = LocalDate.now().dayOfWeek == java.time.DayOfWeek.SUNDAY
                    val todayHolidayEvent = currentBundle.calendarEvents.firstOrNull {
                        it.date == today && it.category.equals("holiday", ignoreCase = true)
                    }
                    if (isTodaySunday || todayHolidayEvent != null) {
                        item {
                            Card(
                                modifier = Modifier.fillMaxWidth(),
                                colors = CardDefaults.cardColors(containerColor = ForestGreen.copy(alpha = 0.08f)),
                                border = BorderStroke(1.dp, ForestGreen.copy(alpha = 0.25f)),
                                shape = RoundedCornerShape(14.dp)
                            ) {
                                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                    Text(
                                        todayHolidayEvent?.title ?: "Sunday — Default Weekly Holiday",
                                        fontWeight = FontWeight.SemiBold,
                                        color = ForestGreen
                                    )
                                    Text(
                                        "Today is counted as a holiday and exempted from attendance penalties and analytics.",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = SlateMuted
                                    )
                                }
                            }
                        }
                    }
                    if (canTeachOrAdmin) {
                        item {
                            val selectedLocalDate = runCatching { LocalDate.parse(teacherAttDateDraft) }.getOrElse { LocalDate.now(java.time.ZoneOffset.UTC) }
                            val isSelectedToday = teacherAttDateDraft == utcTodayIso
                            val visibleTeachers = if (isAdmin) {
                                currentBundle.teachers
                            } else {
                                currentBundle.teachers.filter { it.id == activeTeacherId }
                            }
                            Card(
                                modifier = Modifier.fillMaxWidth(),
                                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                                border = BorderStroke(1.dp, HairlineBorder),
                                shape = RoundedCornerShape(16.dp)
                            ) {
                                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Column(Modifier.weight(1f)) {
                                            Text(
                                                if (isAdmin) "Faculty Attendance" else "My Attendance",
                                                fontWeight = FontWeight.Bold,
                                                color = SlateInk
                                            )
                                            Text(
                                                if (isAdmin) "Admins can add or edit any date, including past entries."
                                                else if (isSelectedToday) "You can add or edit your own attendance for today."
                                                else "Read only — past and future dates cannot be edited by teachers.",
                                                style = MaterialTheme.typography.bodySmall,
                                                color = SlateMuted
                                            )
                                        }
                                        Text(
                                            if (isAdmin || isSelectedToday) "Editable" else "View Only",
                                            style = MaterialTheme.typography.labelSmall,
                                            fontWeight = FontWeight.SemiBold,
                                            color = if (isAdmin || isSelectedToday) ForestGreen else SlateMuted
                                        )
                                    }
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        OutlinedButton(
                                            onClick = { teacherAttDateDraft = selectedLocalDate.minusDays(1).toString() },
                                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)
                                        ) { Text("Prev") }
                                        Text(
                                            teacherAttDateDraft,
                                            fontWeight = FontWeight.SemiBold,
                                            color = SlateInk,
                                            modifier = Modifier.weight(1f)
                                        )
                                        OutlinedButton(
                                            onClick = { teacherAttDateDraft = utcTodayIso },
                                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)
                                        ) { Text("Today") }
                                        OutlinedButton(
                                            onClick = { teacherAttDateDraft = selectedLocalDate.plusDays(1).toString() },
                                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)
                                        ) { Text("Next") }
                                    }
                                    visibleTeachers.forEach { tch ->
                                        val rec = currentBundle.teacherAttendance.find {
                                            it.teacherId == tch.id && it.date == teacherAttDateDraft
                                        }
                                        val canEditRow = isAdmin || (tch.id == activeTeacherId && isSelectedToday)
                                        Column(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .background(WarmCream, RoundedCornerShape(12.dp))
                                                .padding(10.dp),
                                            verticalArrangement = Arrangement.spacedBy(6.dp)
                                        ) {
                                            Row(
                                                modifier = Modifier.fillMaxWidth(),
                                                horizontalArrangement = Arrangement.SpaceBetween
                                            ) {
                                                Text(tch.fullName, fontWeight = FontWeight.SemiBold, color = SlateInk)
                                                Text(
                                                    (rec?.status ?: "unmarked").replaceFirstChar { it.uppercase() },
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = ForestGreen,
                                                    fontWeight = FontWeight.SemiBold
                                                )
                                            }
                                            if (canEditRow) {
                                                Row(
                                                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                                ) {
                                                    listOf("present", "late", "absent", "leave").forEach { status ->
                                                        val picked = rec?.status == status
                                                        OutlinedButton(
                                                            onClick = {
                                                                commitMutation(
                                                                    type = "UPSERT_TEACHER_ATTENDANCE",
                                                                    payload = mapOf(
                                                                        "teacherId" to tch.id,
                                                                        "date" to teacherAttDateDraft,
                                                                        "status" to status
                                                                    ),
                                                                    notice = "Faculty attendance marked $status."
                                                                )
                                                            },
                                                            border = BorderStroke(1.dp, if (picked) ForestGreen else HairlineBorder),
                                                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)
                                                        ) {
                                                            Text(
                                                                status.replaceFirstChar { it.uppercase() },
                                                                color = if (picked) ForestGreen else SlateInk,
                                                                style = MaterialTheme.typography.labelSmall
                                                            )
                                                        }
                                                    }
                                                }
                                            }
                                        }
                                    }
                                    val recentHistory = currentBundle.teacherAttendance
                                        .filter { isAdmin || it.teacherId == activeTeacherId }
                                        .sortedByDescending { it.date }
                                        .take(6)
                                    if (recentHistory.isNotEmpty()) {
                                        Text(
                                            if (isAdmin) "Recent Entries (tap to edit)" else "My Attendance History",
                                            style = MaterialTheme.typography.labelMedium,
                                            fontWeight = FontWeight.SemiBold,
                                            color = SlateMuted
                                        )
                                        recentHistory.forEach { rec ->
                                            val tchName = currentBundle.teachers.find { it.id == rec.teacherId }?.fullName ?: "Teacher"
                                            Row(
                                                modifier = Modifier.fillMaxWidth(),
                                                horizontalArrangement = Arrangement.SpaceBetween,
                                                verticalAlignment = Alignment.CenterVertically
                                            ) {
                                                Text(
                                                    "${rec.date} · $tchName · ${rec.status.replaceFirstChar { it.uppercase() }}",
                                                    style = MaterialTheme.typography.bodySmall,
                                                    color = SlateInk,
                                                    modifier = Modifier.weight(1f)
                                                )
                                                if (isAdmin || rec.date == utcTodayIso) {
                                                    TextButton(onClick = { teacherAttDateDraft = rec.date }) {
                                                        Text(if (rec.date == utcTodayIso && !isAdmin) "Edit Today" else "Edit", color = ForestGreen)
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                    if (isAdmin || isClassIncharge || role == "parent" || role == "student") {
                    item {
                        OutlinedButton(
                            onClick = {
                                val file = PdfAndWhatsAppUtils.exportAttendanceReportPdf(
                                    context,
                                    currentBundle.institute,
                                    today,
                                    currentBundle.students,
                                    currentBundle.classes,
                                    currentBundle.attendance
                                )
                                PdfAndWhatsAppUtils.sharePdf(context, file, "Attendance Report - $today")
                            },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Icon(Icons.Default.PictureAsPdf, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Export Attendance PDF ($today)")
                        }
                    }
                    items(sortStudentsByClassAndRoll(currentBundle.students, currentBundle.classes)) { student ->
                        val att = currentBundle.attendance.find { it.studentId == student.id && it.date == today }
                        val prevAtt = currentBundle.attendance
                            .filter { it.studentId == student.id && it.date < today }
                            .maxByOrNull { it.date }
                        val leaveForToday = currentBundle.leaveRequests
                            .filter {
                                it.requesterRole != "teacher" &&
                                    it.studentId == student.id &&
                                    it.startDate.take(10) <= today &&
                                    it.endDate.take(10) >= today
                            }
                            .minByOrNull {
                                when (it.status) {
                                    "approved" -> 0
                                    "pending" -> 1
                                    else -> 2
                                }
                            }
                        fun formatAttStatus(raw: String?): String = when (raw?.lowercase()) {
                            "excused", "leave" -> "Leave"
                            "present" -> "Present"
                            "late" -> "Late"
                            "absent" -> "Absent"
                            null, "" -> "Unmarked"
                            else -> raw.replaceFirstChar { it.uppercase() }
                        }
                        val statusLabel = formatAttStatus(att?.status)
                        val prevLabel = if (prevAtt != null) {
                            "Previous: ${formatAttStatus(prevAtt.status)} (${prevAtt.date})"
                        } else {
                            "Previous: No prior record"
                        }
                        Card(
                            modifier = Modifier.fillMaxWidth().clickable { overviewStudentId = student.id },
                            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                            border = BorderStroke(1.dp, HairlineBorder),
                            shape = RoundedCornerShape(14.dp)
                        ) {
                            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                        Text("${student.fullName} (Roll ${student.rollNo})", fontWeight = FontWeight.SemiBold, color = SlateInk)
                                        Text(
                                            student.guardianName.ifBlank { "—" },
                                            style = MaterialTheme.typography.bodySmall,
                                            color = SlateMuted
                                        )
                                        Text(
                                            prevLabel,
                                            style = MaterialTheme.typography.labelSmall,
                                            color = SlateMuted
                                        )
                                        if (leaveForToday != null) {
                                            val lvLabel = when (leaveForToday.status) {
                                                "approved" -> "Leave Approved"
                                                "rejected" -> "Leave Rejected"
                                                else -> "Leave Requested"
                                            }
                                            val lvColor = when (leaveForToday.status) {
                                                "approved" -> Color(0xFF0369A1)
                                                "rejected" -> Color(0xFFB91C1C)
                                                else -> Color(0xFFB45309)
                                            }
                                            Text(
                                                if (leaveForToday.reason.isNotBlank()) "$lvLabel (${leaveForToday.reason})" else lvLabel,
                                                style = MaterialTheme.typography.labelSmall,
                                                color = lvColor,
                                                fontWeight = FontWeight.SemiBold
                                            )
                                        }
                                        if (!att?.note.isNullOrBlank()) {
                                            Text(
                                                "Note: ${att?.note}",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = ForestGreen
                                            )
                                        }
                                    }
                                    Text(statusLabel, style = MaterialTheme.typography.labelSmall, color = ForestGreen, fontWeight = FontWeight.SemiBold)
                                }
                                if (isAdmin || isClassIncharge) {
                                    Row(
                                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        listOf("present" to "Present", "late" to "Late", "absent" to "Absent", "excused" to "Leave").forEach { (status, btnLabel) ->
                                            val isSelected = att?.status == status
                                            OutlinedButton(
                                                onClick = {
                                                    commitMutation(
                                                        type = "UPSERT_ATTENDANCE",
                                                        payload = mapOf(
                                                            "studentId" to student.id,
                                                            "classId" to student.classId,
                                                            "date" to today,
                                                            "status" to status
                                                        ),
                                                        notice = "Marked $btnLabel."
                                                    )
                                                },
                                                border = BorderStroke(1.dp, if (isSelected) ForestGreen else HairlineBorder)
                                            ) {
                                                Text(btnLabel)
                                            }
                                        }
                                        OutlinedButton(
                                            onClick = {
                                                attNoteDraft = att?.note ?: ""
                                                noteTargetStudent = student
                                            },
                                            border = BorderStroke(1.dp, HairlineBorder)
                                        ) {
                                            Icon(Icons.Default.EditNote, contentDescription = null, tint = ForestGreen, modifier = Modifier.size(16.dp))
                                            Spacer(Modifier.width(4.dp))
                                            Text("Add Note")
                                        }
                                        OutlinedButton(
                                            onClick = {
                                                PdfAndWhatsAppUtils.openWhatsAppNotification(
                                                    context,
                                                    student.guardianPhone,
                                                    "Attendance update from ${currentBundle.institute.name} for ${student.fullName}."
                                                )
                                            },
                                            border = BorderStroke(1.dp, HairlineBorder)
                                        ) {
                                            Icon(Icons.Default.Message, contentDescription = null, tint = ForestGreen, modifier = Modifier.size(16.dp))
                                            Spacer(Modifier.width(4.dp))
                                            Text("WhatsApp")
                                        }
                                    }
                                }
                            }
                        }
                    }
                    }
                }

                // TAB 2: STANDALONE STUDENTS DIRECTORY
                2 -> LazyColumn(
                    modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                    contentPadding = PaddingValues(vertical = 16.dp)
                ) {
                    item {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                            if (isAdmin) {
                                Button(
                                    onClick = { openStudentEditor(null) },
                                    colors = ButtonDefaults.buttonColors(containerColor = ForestGreen),
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Text("+ Add Student", color = WarmCream)
                                }
                            }
                            OutlinedButton(
                                onClick = {
                                    val file = PdfAndWhatsAppUtils.exportStudentsDirectoryPdf(
                                        context,
                                        currentBundle.institute,
                                        currentBundle.students,
                                        currentBundle.classes
                                    )
                                    PdfAndWhatsAppUtils.sharePdf(context, file, "Student Directory")
                                },
                                modifier = if (isAdmin) Modifier else Modifier.fillMaxWidth()
                            ) {
                                Icon(Icons.Default.PictureAsPdf, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("Export PDF")
                            }
                        }
                    }
                    item {
                        OutlinedTextField(
                            value = stuDirSearch,
                            onValueChange = { stuDirSearch = it },
                            label = { Text("Search students, ID, roll, or phone") },
                            leadingIcon = { Icon(Icons.Default.Search, contentDescription = null, tint = SlateMuted) },
                            trailingIcon = {
                                if (stuDirSearch.isNotBlank()) {
                                    IconButton(onClick = { stuDirSearch = "" }) {
                                        Icon(Icons.Default.Close, contentDescription = "Clear search", tint = SlateMuted)
                                    }
                                }
                            },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                    val stuQuery = stuDirSearch.trim().lowercase()
                    val filteredDirStudents = sortStudentsByClassAndRoll(currentBundle.students, currentBundle.classes)
                        .filter { s ->
                            if (stuQuery.isEmpty()) true
                            else {
                                val clsName = currentBundle.classes.find { it.id == s.classId }?.name.orEmpty()
                                s.fullName.lowercase().contains(stuQuery) ||
                                    s.admissionNo.lowercase().contains(stuQuery) ||
                                    s.rollNo.lowercase().contains(stuQuery) ||
                                    s.phone.lowercase().contains(stuQuery) ||
                                    s.guardianPhone.lowercase().contains(stuQuery) ||
                                    s.section.lowercase().contains(stuQuery) ||
                                    clsName.lowercase().contains(stuQuery)
                            }
                        }
                    if (currentBundle.students.isEmpty()) {
                        item {
                            Text("No students enrolled yet.", style = MaterialTheme.typography.bodySmall, color = SlateMuted)
                        }
                    } else if (filteredDirStudents.isEmpty()) {
                        item {
                            Text("No students match \"${stuDirSearch.trim()}\".", style = MaterialTheme.typography.bodySmall, color = SlateMuted)
                        }
                    } else {
                        if (isAdmin) {
                            item {
                                val visibleIds = filteredDirStudents.map { it.id }.toSet()
                                val allChecked = visibleIds.isNotEmpty() && visibleIds.all { selectedBulkStudentIds.contains(it) }
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        modifier = Modifier.clickable {
                                            selectedBulkStudentIds = if (allChecked) selectedBulkStudentIds - visibleIds else selectedBulkStudentIds + visibleIds
                                        }
                                    ) {
                                        Checkbox(
                                            checked = allChecked,
                                            onCheckedChange = {
                                                selectedBulkStudentIds = if (allChecked) selectedBulkStudentIds - visibleIds else selectedBulkStudentIds + visibleIds
                                            }
                                        )
                                        Text(
                                            if (selectedBulkStudentIds.isNotEmpty()) "${selectedBulkStudentIds.size} selected" else "Select all",
                                            style = MaterialTheme.typography.labelLarge,
                                            color = SlateInk
                                        )
                                    }
                                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                        if (selectedBulkStudentIds.isNotEmpty()) {
                                            TextButton(onClick = { selectedBulkStudentIds = emptySet() }) {
                                                Text("Clear")
                                            }
                                        }
                                        Button(
                                            onClick = {
                                                openPromoteModal(
                                                    initialTab = "students",
                                                    studentIds = if (selectedBulkStudentIds.isNotEmpty()) selectedBulkStudentIds else visibleIds
                                                )
                                            },
                                            colors = ButtonDefaults.buttonColors(containerColor = ForestGreen),
                                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                                        ) {
                                            Text(
                                                if (selectedBulkStudentIds.isNotEmpty()) "Promote (${selectedBulkStudentIds.size})" else "Promote",
                                                color = WarmCream,
                                                style = MaterialTheme.typography.labelMedium
                                            )
                                        }
                                    }
                                }
                            }
                        }
                        items(filteredDirStudents) { stu ->
                            val cls = currentBundle.classes.find { it.id == stu.classId }
                            val stuPwSet = isPasswordAlreadySet(currentBundle, "student:${stu.id}")
                            val parPwSet = isPasswordAlreadySet(currentBundle, "parent:${stu.id}")
                            val classOrGrade = cls?.gradeLevel?.ifBlank { cls.name } ?: stu.section
                            val stuTempPw = buildStudentTempPassword(classOrGrade, stu.rollNo, stu.fullName)
                            val parTempPw = buildParentTempPassword(classOrGrade, stu.rollNo, stu.guardianName.ifBlank { "Parent" })
                            val isSelectedBulk = selectedBulkStudentIds.contains(stu.id)

                            Card(
                                modifier = Modifier.fillMaxWidth().clickable { overviewStudentId = stu.id },
                                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                                border = BorderStroke(1.dp, if (isSelectedBulk) ForestGreen else HairlineBorder),
                                shape = RoundedCornerShape(14.dp)
                            ) {
                                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        if (isAdmin) {
                                            Checkbox(
                                                checked = isSelectedBulk,
                                                onCheckedChange = {
                                                    selectedBulkStudentIds = if (isSelectedBulk) selectedBulkStudentIds - stu.id else selectedBulkStudentIds + stu.id
                                                }
                                            )
                                        }
                                        Column(Modifier.weight(1f)) {
                                            Text(stu.fullName, fontWeight = FontWeight.SemiBold, color = SlateInk)
                                            Text(
                                                "${cls?.name ?: stu.section} · Roll ${stu.rollNo} · Blood: ${stu.bloodGroup.ifBlank { "Not Set" }}",
                                                style = MaterialTheme.typography.bodySmall,
                                                color = SlateMuted
                                            )
                                            Text(
                                                "Parent: ${stu.guardianName.ifBlank { "—" }} · ${stu.phone.ifBlank { stu.guardianPhone }}",
                                                style = MaterialTheme.typography.bodySmall,
                                                color = SlateMuted
                                            )
                                        }
                                        Row(verticalAlignment = Alignment.CenterVertically) {
                                            IconButton(onClick = {
                                                val stuGrades = currentBundle.grades.filter { it.studentId == stu.id }
                                                val file = PdfAndWhatsAppUtils.exportReportCardPdf(
                                                    context,
                                                    currentBundle.institute,
                                                    stu,
                                                    stuGrades,
                                                    designSettings = pdfDesignSettings,
                                                    positionLabel = computeClassPositionForStudent(stu.id, stu.classId)
                                                )
                                                PdfAndWhatsAppUtils.shareReportCardPdf(context, file, stu.fullName)
                                            }) {
                                                Icon(Icons.Default.Description, contentDescription = "Report Card PDF", tint = ForestGreen)
                                            }
                                            if (isAdmin) {
                                                IconButton(onClick = {
                                                    openPromoteModal(initialTab = "students", studentIds = setOf(stu.id))
                                                }) {
                                                    Icon(Icons.Default.TrendingUp, contentDescription = "Promote student", tint = ForestGreen)
                                                }
                                                IconButton(onClick = { openStudentEditor(stu) }) {
                                                    Icon(Icons.Default.Edit, contentDescription = "Edit student", tint = ForestGreen)
                                                }
                                                IconButton(onClick = {
                                                    requestConfirmation(
                                                        title = "Delete Student?",
                                                        message = "Remove \"${stu.fullName}\"?",
                                                        confirmLabel = "Delete",
                                                        isDestructive = true,
                                                        type = "DELETE_STUDENT",
                                                        payload = mapOf("id" to stu.id),
                                                        notice = "Student removed."
                                                    )
                                                }) {
                                                    Icon(Icons.Default.Delete, contentDescription = "Delete student", tint = MaterialTheme.colorScheme.error)
                                                }
                                            }
                                        }
                                    }
                                    if (isAdmin) {
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                                        ) {
                                            if (stuPwSet) {
                                                Text("Student: Password set", style = MaterialTheme.typography.labelSmall, color = ForestGreen)
                                            } else {
                                                Text("Student Temp: $stuTempPw", style = MaterialTheme.typography.labelSmall, color = SlateMuted)
                                                IconButton(
                                                    onClick = { copyTempPassword(stuTempPw) },
                                                    modifier = Modifier.size(22.dp)
                                                ) {
                                                    Icon(Icons.Default.ContentCopy, contentDescription = "Copy student temp password", tint = ForestGreen, modifier = Modifier.size(14.dp))
                                                }
                                            }
                                            Spacer(Modifier.width(8.dp))
                                            if (parPwSet) {
                                                Text("Parent: Password set", style = MaterialTheme.typography.labelSmall, color = ForestGreen)
                                            } else {
                                                Text("Parent Temp: $parTempPw", style = MaterialTheme.typography.labelSmall, color = SlateMuted)
                                                IconButton(
                                                    onClick = { copyTempPassword(parTempPw) },
                                                    modifier = Modifier.size(22.dp)
                                                ) {
                                                    Icon(Icons.Default.ContentCopy, contentDescription = "Copy parent temp password", tint = ForestGreen, modifier = Modifier.size(14.dp))
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                // TAB 3: SCHEDULE (TIMETABLE, CALENDAR, FEES, GRADES & HW)
                3 -> Column(modifier = Modifier.fillMaxSize()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState())
                            .padding(horizontal = 16.dp, vertical = 10.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        FilterChip(selected = moreSubTab == 0, onClick = { moreSubTab = 0 }, label = { Text("Timetable") })
                        FilterChip(selected = moreSubTab == 1, onClick = { moreSubTab = 1 }, label = { Text("Calendar") })
                        if (isAdmin || isClassIncharge || role == "parent" || role == "student") {
                            FilterChip(selected = moreSubTab == 2, onClick = { moreSubTab = 2 }, label = { Text("Fees") })
                        }
                        FilterChip(selected = moreSubTab == 3, onClick = { moreSubTab = 3 }, label = { Text("Grades & HW") })
                    }
                    AnimatedContent(
                        targetState = moreSubTab,
                        transitionSpec = eduNexContentSpec(),
                        modifier = Modifier.weight(1f),
                        label = "schedule_subtab_transition"
                    ) { subIdx ->
                        LazyColumn(
                            modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                            contentPadding = PaddingValues(bottom = 16.dp)
                        ) {
                            when (subIdx) {
                                0 -> {
                                    if (currentBundle.timetable.isEmpty()) {
                                        item {
                                            Text("No timetable slots configured yet.", style = MaterialTheme.typography.bodySmall, color = SlateMuted)
                                        }
                                    } else {
                                        items(currentBundle.timetable) { slot ->
                                            val cls = currentBundle.classes.find { it.id == slot.classId }
                                            Card(
                                                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                                                border = BorderStroke(1.dp, HairlineBorder),
                                                shape = RoundedCornerShape(14.dp)
                                            ) {
                                                Row(
                                                    modifier = Modifier.fillMaxWidth().padding(14.dp),
                                                    horizontalArrangement = Arrangement.SpaceBetween
                                                ) {
                                                    Column {
                                                        Text("${slot.dayOfWeek} · P${slot.periodNumber} · ${slot.subject}", fontWeight = FontWeight.SemiBold, color = SlateInk)
                                                        Text("${cls?.name ?: ""} · ${slot.startTime}-${slot.endTime}", style = MaterialTheme.typography.bodySmall, color = SlateMuted)
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }
                                1 -> {
                                    if (isAdmin) {
                                        item {
                                            Button(
                                                onClick = {
                                                    evtTitleDraft = ""
                                                    evtDateDraft = LocalDate.now().toString()
                                                    evtLocationDraft = ""
                                                    showEventDialog = true
                                                },
                                                colors = ButtonDefaults.buttonColors(containerColor = ForestGreen),
                                                modifier = Modifier.fillMaxWidth()
                                            ) {
                                                Text("+ Add Calendar Event", color = WarmCream)
                                            }
                                        }
                                    }
                                    items(currentBundle.calendarEvents) { evt ->
                                        Card(
                                            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                                            border = BorderStroke(1.dp, HairlineBorder),
                                            shape = RoundedCornerShape(14.dp)
                                        ) {
                                            Row(
                                                modifier = Modifier.fillMaxWidth().padding(14.dp),
                                                horizontalArrangement = Arrangement.SpaceBetween,
                                                verticalAlignment = Alignment.CenterVertically
                                            ) {
                                                Column(Modifier.weight(1f)) {
                                                    Text(evt.title, fontWeight = FontWeight.SemiBold, color = SlateInk)
                                                    Text("${evt.date} · ${evt.location ?: "Campus"}", style = MaterialTheme.typography.bodySmall, color = SlateMuted)
                                                }
                                                if (isAdmin) {
                                                    IconButton(onClick = {
                                                        requestConfirmation(
                                                            title = "Delete Event?",
                                                            message = "Remove \"${evt.title}\"?",
                                                            confirmLabel = "Delete",
                                                            isDestructive = true,
                                                            type = "DELETE_CALENDAR_EVENT",
                                                            payload = mapOf("id" to evt.id),
                                                            notice = "Event removed."
                                                        )
                                                    }) {
                                                        Icon(Icons.Default.Delete, contentDescription = "Delete", tint = MaterialTheme.colorScheme.error)
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }
                                2 -> {
                                    val feeGrades = mergeClassLabels(
                                        currentBundle.institute.classCatalog,
                                        currentBundle.classes
                                    )
                                    val feeSections = if (feeFilterGrade == "all") {
                                        currentBundle.classes
                                    } else {
                                        currentBundle.classes.filter {
                                            it.gradeLevel.trim().equals(feeFilterGrade.trim(), ignoreCase = true)
                                        }
                                    }
                                    val filteredFees = currentBundle.fees.filter { inv ->
                                        val stu = currentBundle.students.find { it.id == inv.studentId }
                                        when {
                                            feeFilterSectionId != "all" -> stu?.classId == feeFilterSectionId
                                            feeFilterGrade != "all" -> {
                                                val cls = currentBundle.classes.find { it.id == stu?.classId }
                                                cls?.gradeLevel?.trim().equals(feeFilterGrade.trim(), ignoreCase = true)
                                            }
                                            else -> true
                                        }
                                    }
                                    item {
                                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                                            if (isAdmin) {
                                                Button(
                                                    enabled = currentBundle.students.isNotEmpty() || isAdmin,
                                                    onClick = {
                                                        val defaultStu = when {
                                                            feeFilterSectionId != "all" -> currentBundle.students.firstOrNull { it.classId == feeFilterSectionId }
                                                            feeFilterGrade != "all" -> currentBundle.students.firstOrNull { stu ->
                                                                currentBundle.classes.find { it.id == stu.classId }?.gradeLevel?.trim().equals(feeFilterGrade.trim(), ignoreCase = true)
                                                            }
                                                            else -> null
                                                        } ?: currentBundle.students.firstOrNull()
                                                        feeStudentIdDraft = defaultStu?.id.orEmpty()
                                                        feeTitleDraft = "Term Tuition Fee"
                                                        val defaultCls = defaultStu?.let { s -> currentBundle.classes.find { it.id == s.classId } }
                                                        feeAmountDraft = if (defaultStu != null && defaultStu.monthlyFee > 0.0) {
                                                            defaultStu.monthlyFee.toInt().toString()
                                                        } else {
                                                            (getSavedDefaultFeeForClass(defaultCls?.id, defaultCls?.gradeLevel)
                                                                ?: getDefaultStudentFeeForClass(defaultCls?.gradeLevel)).toInt().toString()
                                                        }
                                                        showFeeDialog = true
                                                    },
                                                    colors = ButtonDefaults.buttonColors(containerColor = ForestGreen),
                                                    modifier = Modifier.weight(1f)
                                                ) {
                                                    Text("+ Issue Invoice", color = WarmCream)
                                                }
                                            }
                                            OutlinedButton(
                                                onClick = {
                                                    val file = PdfAndWhatsAppUtils.exportFeeLedgerPdf(
                                                        context,
                                                        currentBundle.institute,
                                                        filteredFees,
                                                        currentBundle.students
                                                    )
                                                    PdfAndWhatsAppUtils.sharePdf(context, file, "Fee Ledger Report")
                                                },
                                                modifier = if (isAdmin) Modifier else Modifier.fillMaxWidth()
                                            ) {
                                                Icon(Icons.Default.PictureAsPdf, contentDescription = null, modifier = Modifier.size(18.dp))
                                                Spacer(Modifier.width(4.dp))
                                                Text("Export PDF")
                                            }
                                        }
                                    }
                                    if (role != "student" && (feeGrades.isNotEmpty() || isAdmin)) {
                                        item {
                                            LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                                item {
                                                    FilterChip(
                                                        selected = feeFilterGrade == "all",
                                                        onClick = {
                                                            feeFilterGrade = "all"
                                                            feeFilterSectionId = "all"
                                                        },
                                                        label = { Text("All Classes") }
                                                    )
                                                }
                                                items(feeGrades) { grade ->
                                                    FilterChip(
                                                        selected = feeFilterGrade.equals(grade, ignoreCase = true),
                                                        onClick = {
                                                            feeFilterGrade = grade
                                                            feeFilterSectionId = "all"
                                                        },
                                                        label = { Text(grade) }
                                                    )
                                                }
                                                if (isAdmin) {
                                                    item {
                                                        FilterChip(
                                                            selected = false,
                                                            onClick = {
                                                                selectedClassPresets = emptySet()
                                                                manualClassDraft = ""
                                                                onClassCreatedCallback = { newGrade ->
                                                                    feeFilterGrade = newGrade
                                                                    feeFilterSectionId = "all"
                                                                }
                                                                showAddClassOnlyDialog = true
                                                            },
                                                            label = { Text("+ Add Class", color = ForestGreen, fontWeight = FontWeight.SemiBold) }
                                                        )
                                                    }
                                                }
                                            }
                                        }
                                    }
                                    if (role != "student" && (feeSections.isNotEmpty() || isAdmin)) {
                                        item {
                                            LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                                item {
                                                    FilterChip(
                                                        selected = feeFilterSectionId == "all",
                                                        onClick = { feeFilterSectionId = "all" },
                                                        label = { Text("All Sections") }
                                                    )
                                                }
                                                items(feeSections) { sec ->
                                                    FilterChip(
                                                        selected = feeFilterSectionId == sec.id,
                                                        onClick = { feeFilterSectionId = sec.id },
                                                        label = {
                                                            Text(
                                                                if (feeFilterGrade == "all") "${sec.gradeLevel} ${sec.section}"
                                                                else "Sec ${sec.section}"
                                                            )
                                                        }
                                                    )
                                                }
                                                if (isAdmin) {
                                                    item {
                                                        FilterChip(
                                                            selected = false,
                                                            onClick = {
                                                                val presetGrade = if (feeFilterGrade != "all") feeFilterGrade else allClassLabels.firstOrNull().orEmpty()
                                                                openSectionCreator(presetGrade) { newSecId ->
                                                                    val createdSec = currentBundle.classes.find { it.id == newSecId }
                                                                    if (createdSec != null && createdSec.gradeLevel.isNotBlank()) {
                                                                        feeFilterGrade = createdSec.gradeLevel
                                                                    }
                                                                    feeFilterSectionId = newSecId
                                                                }
                                                            },
                                                            label = { Text("+ Add Section", color = ForestGreen, fontWeight = FontWeight.SemiBold) }
                                                        )
                                                    }
                                                }
                                            }
                                        }
                                    }
                                    items(filteredFees) { inv ->
                                        val stu = currentBundle.students.find { it.id == inv.studentId }
                                        val feeStatus = inv.status.replaceFirstChar { it.uppercase() }
                                        Card(
                                            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                                            border = BorderStroke(1.dp, HairlineBorder),
                                            shape = RoundedCornerShape(14.dp)
                                        ) {
                                            Row(
                                                modifier = Modifier.fillMaxWidth().padding(14.dp),
                                                horizontalArrangement = Arrangement.SpaceBetween,
                                                verticalAlignment = Alignment.CenterVertically
                                            ) {
                                                Column(Modifier.weight(1f)) {
                                                    Text("${inv.title} · ${stu?.fullName ?: ""}", fontWeight = FontWeight.SemiBold, color = SlateInk)
                                                    Text("Due ${inv.dueDate} · $feeStatus", style = MaterialTheme.typography.bodySmall, color = SlateMuted)
                                                }
                                                Text("Rs ${inv.amountPaid.toInt()} / Rs ${inv.amountDue.toInt()}", fontWeight = FontWeight.Bold, color = ForestGreen)
                                                if (isAdmin && inv.status != "paid") {
                                                    IconButton(onClick = {
                                                        payTargetInvoice = inv
                                                        payAmountDraft = (inv.amountDue - inv.amountPaid).toInt().toString()
                                                    }) {
                                                        Icon(Icons.Default.Payments, contentDescription = "Pay", tint = ForestGreen)
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }
                                else -> {
                                    // SUB-TAB 3: GRADES & HOMEWORK
                                    item {
                                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                            if (canTeachOrAdmin) {
                                                Button(
                                                    enabled = currentBundle.classes.isNotEmpty(),
                                                    onClick = { openClassTestBuilder() },
                                                    colors = ButtonDefaults.buttonColors(containerColor = ForestGreen),
                                                    modifier = Modifier.fillMaxWidth()
                                                ) {
                                                    Text("+ New Class Test (Multi-Subject)", color = WarmCream)
                                                }
                                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                                    OutlinedButton(
                                                        enabled = currentBundle.students.isNotEmpty() || isAdmin,
                                                        onClick = {
                                                            val firstStu = currentBundle.students.firstOrNull()
                                                            val firstSec = currentBundle.classes.find { it.id == firstStu?.classId }
                                                            editingGradeId = null
                                                            grdStudentIdDraft = firstStu?.id.orEmpty()
                                                            grdSubjectDraft = getEffectiveSectionSubjects(firstSec).first()
                                                            grdAssessDraft = ""
                                                            grdScoreDraft = "85"
                                                            grdMaxDraft = "100"
                                                            showGradeDialog = true
                                                        },
                                                        modifier = Modifier.weight(1f)
                                                    ) {
                                                        Text("+ Single Grade")
                                                    }
                                                    OutlinedButton(
                                                        enabled = currentBundle.classes.isNotEmpty() || (isAdmin && allClassLabels.isNotEmpty()),
                                                        onClick = {
                                                            val firstSec = currentBundle.classes.firstOrNull()
                                                            hwClassIdDraft = firstSec?.id.orEmpty()
                                                            hwSubjectDraft = getEffectiveSectionSubjects(firstSec).first()
                                                            hwTitleDraft = ""
                                                            showHomeworkDialog = true
                                                        },
                                                        modifier = Modifier.weight(1f)
                                                    ) {
                                                        Text("+ Homework")
                                                    }
                                                }
                                            }
                                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                                                OutlinedButton(
                                                    onClick = { showPdfOptionsDialog = true },
                                                    modifier = Modifier.weight(1f)
                                                ) {
                                                    Text(if (pdfDesignSettings.isPro) "Pro PDF: On" else "Pro PDF Style")
                                                }
                                                currentBundle.classes.firstOrNull()?.let { cls ->
                                                    OutlinedButton(
                                                        onClick = {
                                                            val secStudents = currentBundle.students.filter { it.classId == cls.id }
                                                            val secGrades = currentBundle.grades.filter { it.classId == cls.id }
                                                            val file = PdfAndWhatsAppUtils.exportSectionResultPdf(
                                                                context,
                                                                currentBundle.institute,
                                                                cls,
                                                                secStudents,
                                                                secGrades,
                                                                designSettings = pdfDesignSettings
                                                            )
                                                            PdfAndWhatsAppUtils.sharePdf(context, file, "Result Sheet - ${cls.name}")
                                                        },
                                                        modifier = Modifier.weight(1f)
                                                    ) {
                                                        Text("Result Sheet PDF")
                                                    }
                                                }
                                            }
                                            currentBundle.students.firstOrNull()?.let { stu ->
                                                OutlinedButton(
                                                    onClick = {
                                                        val stuGrades = currentBundle.grades.filter { it.studentId == stu.id }
                                                        val file = PdfAndWhatsAppUtils.exportReportCardPdf(
                                                            context,
                                                            currentBundle.institute,
                                                            stu,
                                                            stuGrades,
                                                            designSettings = pdfDesignSettings,
                                                            positionLabel = computeClassPositionForStudent(stu.id, stu.classId)
                                                        )
                                                        PdfAndWhatsAppUtils.shareReportCardPdf(context, file, stu.fullName)
                                                    },
                                                    modifier = Modifier.fillMaxWidth()
                                                ) {
                                                    Text("Export & Share Report Card PDF (${stu.fullName})")
                                                }
                                            }
                                        }
                                    }
                                    items(currentBundle.grades) { g ->
                                        val stu = currentBundle.students.find { it.id == g.studentId }
                                        Card(
                                            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                                            border = BorderStroke(1.dp, HairlineBorder),
                                            shape = RoundedCornerShape(14.dp)
                                        ) {
                                            Row(
                                                modifier = Modifier.fillMaxWidth().padding(14.dp),
                                                horizontalArrangement = Arrangement.SpaceBetween,
                                                verticalAlignment = Alignment.CenterVertically
                                            ) {
                                                Column(Modifier.weight(1f)) {
                                                    Text("${g.subject} · ${g.assessmentName}", fontWeight = FontWeight.SemiBold, color = SlateInk)
                                                    Text("${stu?.fullName ?: "Student"} · ${g.term}", style = MaterialTheme.typography.bodySmall, color = SlateMuted)
                                                }
                                                Text("${g.percentage}% (${g.letterGrade})", fontWeight = FontWeight.Bold, color = ForestGreen)
                                                if (canTeachOrAdmin) {
                                                    IconButton(onClick = {
                                                        editingGradeId = g.id
                                                        grdStudentIdDraft = g.studentId
                                                        grdSubjectDraft = g.subject
                                                        grdAssessDraft = g.assessmentName
                                                        grdScoreDraft = g.score.toInt().toString()
                                                        grdMaxDraft = g.maxScore.toInt().toString()
                                                        showGradeDialog = true
                                                    }) {
                                                        Icon(Icons.Default.Edit, contentDescription = "Edit Grade", tint = ForestGreen)
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                // TAB 4: CAMPUS -> CLASSES, SECTIONS (WITH PER-SECTION SUBJECTS), STUDENTS & TEACHERS
                else -> Column(modifier = Modifier.fillMaxSize()) {
                    if (isAdmin) {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            FilterChip(
                                selected = campusSubTab == 0,
                                onClick = { campusSubTab = 0 },
                                label = { Text("Classes") }
                            )
                            FilterChip(
                                selected = campusSubTab == 1,
                                onClick = { campusSubTab = 1 },
                                label = { Text("Students (${currentBundle.students.size})") }
                            )
                            FilterChip(
                                selected = campusSubTab == 2,
                                onClick = { campusSubTab = 2 },
                                label = { Text("Teachers (${currentBundle.teachers.size})") }
                            )
                        }
                    }

                    val effectiveSubTab = if (isAdmin) campusSubTab else 0
                    val activeSec = managingSectionId?.let { id -> currentBundle.classes.find { it.id == id } }
                    val campusNavKey = Triple(effectiveSubTab, openedClassGrade, activeSec?.id)

                    AnimatedContent(
                        targetState = campusNavKey,
                        transitionSpec = eduNexContentSpec(),
                        modifier = Modifier.weight(1f),
                        label = "campus_nav_transition"
                    ) { (subTab, openGrade, secId) ->
                        LazyColumn(
                            modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                            contentPadding = PaddingValues(top = 4.dp, bottom = 16.dp)
                        ) {
                            when {
                                subTab == 0 && openGrade == null -> {
                                    // LEVEL 1: CLASSES LIST (Add Class only)
                                    if (isAdmin) {
                                        item {
                                            Row(
                                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                                modifier = Modifier.fillMaxWidth()
                                            ) {
                                                Button(
                                                    onClick = {
                                                        selectedClassPresets = emptySet()
                                                        manualClassDraft = ""
                                                        showAddClassOnlyDialog = true
                                                    },
                                                    colors = ButtonDefaults.buttonColors(containerColor = ForestGreen),
                                                    modifier = Modifier.weight(1f)
                                                ) {
                                                    Text("+ Add Class", color = WarmCream)
                                                }
                                                if (allClassLabels.isNotEmpty()) {
                                                    OutlinedButton(
                                                        onClick = { openPromoteModal(initialTab = "classes") },
                                                        modifier = Modifier.weight(1f)
                                                    ) {
                                                        Text("Promote", color = ForestGreen)
                                                    }
                                                }
                                            }
                                        }
                                    }
                                    if (allClassLabels.isEmpty()) {
                                        item {
                                            Text("No classes added yet. Tap + Add Class to create PG, Class 1–12, or custom classes.", style = MaterialTheme.typography.bodySmall, color = SlateMuted)
                                        }
                                    } else {
                                        items(allClassLabels) { grade ->
                                            val sections = currentBundle.classes.filter {
                                                it.gradeLevel.trim().ifBlank { it.name }.equals(grade, ignoreCase = true)
                                            }
                                            val secIds = sections.map { it.id }.toSet()
                                            val stuCount = currentBundle.students.count { secIds.contains(it.classId) }
                                            val subCount = sections.flatMap { getEffectiveSectionSubjects(it) }
                                                .map { it.lowercase() }.toSet().size
                                            val years = sections.mapNotNull { it.academicYear.trim().takeIf(String::isNotEmpty) }.distinct()
                                            val yearText = if (years.isNotEmpty()) " · ${years.joinToString(", ")}" else ""
                                            Card(
                                                onClick = {
                                                    openedClassGrade = grade
                                                    managingSectionId = null
                                                },
                                                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                                                border = BorderStroke(1.dp, HairlineBorder),
                                                shape = RoundedCornerShape(14.dp),
                                                modifier = Modifier.fillMaxWidth()
                                            ) {
                                                Row(
                                                    modifier = Modifier.padding(16.dp).fillMaxWidth(),
                                                    horizontalArrangement = Arrangement.SpaceBetween,
                                                    verticalAlignment = Alignment.CenterVertically
                                                ) {
                                                    Column(Modifier.weight(1f)) {
                                                        Text(grade, fontWeight = FontWeight.Bold, color = SlateInk)
                                                        Text(
                                                            if (sections.isEmpty()) {
                                                                "No sections yet · tap to add sections"
                                                            } else {
                                                                "${sections.size} sections · $stuCount students · $subCount subjects$yearText"
                                                            },
                                                            style = MaterialTheme.typography.bodySmall,
                                                            color = SlateMuted
                                                        )
                                                    }
                                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                                        if (isAdmin) {
                                                            IconButton(onClick = {
                                                                openPromoteModal(initialTab = "classes", gradeLevels = setOf(grade))
                                                            }) {
                                                                Icon(Icons.Default.TrendingUp, contentDescription = "Promote class", tint = ForestGreen)
                                                            }
                                                        }
                                                        if (isAdmin && sections.isEmpty()) {
                                                            IconButton(onClick = {
                                                                val nextCatalog = allClassLabels.filterNot { it.equals(grade, ignoreCase = true) }
                                                                requestConfirmation(
                                                                    title = "Remove Empty Class?",
                                                                    message = "Remove \"$grade\" from campus classes?",
                                                                    confirmLabel = "Remove",
                                                                    isDestructive = true,
                                                                    type = "UPDATE_INSTITUTE",
                                                                    payload = mapOf("classCatalog" to nextCatalog),
                                                                    notice = "Class removed."
                                                                )
                                                            }) {
                                                                Icon(Icons.Default.Delete, contentDescription = "Remove class", tint = MaterialTheme.colorScheme.error)
                                                            }
                                                        }
                                                        Icon(Icons.Default.ChevronRight, contentDescription = "Open", tint = ForestGreen)
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }

                                subTab == 0 && secId != null -> {
                                    // LEVEL 3: MANAGE STUDENTS INSIDE SECTION
                                    val targetSec = currentBundle.classes.find { it.id == secId }
                                    if (targetSec != null) {
                                        val sectionStudents = sortStudentsByRollNo(currentBundle.students.filter { it.classId == targetSec.id })
                                        item {
                                            Row(verticalAlignment = Alignment.CenterVertically) {
                                                IconButton(onClick = { managingSectionId = null }) {
                                                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                                                }
                                                Column(Modifier.weight(1f)) {
                                                    Text("${targetSec.name} · Students", fontWeight = FontWeight.Bold, color = SlateInk)
                                                    Text("${sectionStudents.size} enrolled", style = MaterialTheme.typography.bodySmall, color = SlateMuted)
                                                }
                                                if (isAdmin) {
                                                    IconButton(onClick = {
                                                        openPromoteModal(
                                                            initialTab = if (sectionStudents.isNotEmpty()) "students" else "sections",
                                                            studentIds = sectionStudents.map { it.id }.toSet(),
                                                            sectionIds = setOf(targetSec.id)
                                                        )
                                                    }) {
                                                        Icon(Icons.Default.TrendingUp, contentDescription = "Promote section", tint = ForestGreen)
                                                    }
                                                    Button(
                                                        onClick = { openStudentEditor(null, targetSec.id) },
                                                        colors = ButtonDefaults.buttonColors(containerColor = ForestGreen)
                                                    ) {
                                                        Text("+ Student", color = WarmCream)
                                                    }
                                                }
                                            }
                                        }
                                        if (sectionStudents.isEmpty()) {
                                            item {
                                                Text("No students in this section yet.", style = MaterialTheme.typography.bodySmall, color = SlateMuted)
                                            }
                                        } else {
                                            items(sectionStudents) { stu ->
                                                Card(
                                                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                                                    border = BorderStroke(1.dp, HairlineBorder),
                                                    shape = RoundedCornerShape(14.dp)
                                                ) {
                                                    Row(
                                                        modifier = Modifier.fillMaxWidth().padding(14.dp),
                                                        horizontalArrangement = Arrangement.SpaceBetween,
                                                        verticalAlignment = Alignment.CenterVertically
                                                    ) {
                                                        Column(Modifier.weight(1f)) {
                                                            Text("${stu.fullName} (Roll ${stu.rollNo})", fontWeight = FontWeight.SemiBold, color = SlateInk)
                                                            Text(
                                                                "Phone: ${stu.phone.ifBlank { stu.guardianPhone }} · Blood: ${stu.bloodGroup.ifBlank { "Not Set" }}",
                                                                style = MaterialTheme.typography.bodySmall,
                                                                color = SlateMuted
                                                            )
                                                        }
                                                        if (isAdmin) {
                                                            Row {
                                                                IconButton(onClick = { openStudentEditor(stu) }) {
                                                                    Icon(Icons.Default.Edit, contentDescription = "Edit student", tint = ForestGreen)
                                                                }
                                                                IconButton(onClick = {
                                                                    requestConfirmation(
                                                                        title = "Delete Student?",
                                                                        message = "Remove \"${stu.fullName}\"?",
                                                                        confirmLabel = "Delete",
                                                                        isDestructive = true,
                                                                        type = "DELETE_STUDENT",
                                                                        payload = mapOf("id" to stu.id),
                                                                        notice = "Student removed."
                                                                    )
                                                                }) {
                                                                    Icon(Icons.Default.Delete, contentDescription = "Delete", tint = MaterialTheme.colorScheme.error)
                                                                }
                                                            }
                                                        }
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }

                                subTab == 0 && openGrade != null -> {
                                    // LEVEL 2: OPENED CLASS -> SECTIONS (Subjects configured per section)
                                    val classSections = currentBundle.classes.filter {
                                        it.gradeLevel.trim().ifBlank { it.name }.equals(openGrade, ignoreCase = true)
                                    }
                                    item {
                                        Row(verticalAlignment = Alignment.CenterVertically) {
                                            IconButton(onClick = { openedClassGrade = null }) {
                                                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                                            }
                                            Column(Modifier.weight(1f)) {
                                                Text(openGrade, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleMedium)
                                                Text("${classSections.size} sections · Subjects managed per section", style = MaterialTheme.typography.bodySmall, color = SlateMuted)
                                            }
                                        }
                                    }
                                    if (isAdmin) {
                                        item {
                                            LaunchedEffect(openGrade, currentBundle.institute.classDefaultFees) {
                                                val savedVal = getSavedDefaultFeeForClass(gradeLevel = openGrade)
                                                    ?: getDefaultStudentFeeForClass(openGrade)
                                                classDefaultFeeDraft = savedVal.toInt().toString()
                                            }
                                            Card(
                                                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                                                border = BorderStroke(1.dp, HairlineBorder),
                                                shape = RoundedCornerShape(14.dp),
                                                modifier = Modifier.fillMaxWidth()
                                            ) {
                                                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                                    Text(
                                                        "Default Monthly Fee (Rs)",
                                                        fontWeight = FontWeight.SemiBold,
                                                        color = SlateInk
                                                    )
                                                    Text(
                                                        "Applied automatically when enrolling new students or creating fee invoices in $openGrade.",
                                                        style = MaterialTheme.typography.bodySmall,
                                                        color = SlateMuted
                                                    )
                                                    Row(
                                                        modifier = Modifier.fillMaxWidth(),
                                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                                        verticalAlignment = Alignment.CenterVertically
                                                    ) {
                                                        OutlinedTextField(
                                                            value = classDefaultFeeDraft,
                                                            onValueChange = { classDefaultFeeDraft = it.filter { ch -> ch.isDigit() || ch == '.' } },
                                                            label = { Text("Amount (Rs)") },
                                                            singleLine = true,
                                                            modifier = Modifier.weight(1f)
                                                        )
                                                        Button(
                                                            onClick = {
                                                                val amount = classDefaultFeeDraft.toDoubleOrNull()
                                                                if (amount == null || amount <= 0.0) {
                                                                    Toast.makeText(context, "Enter a valid positive fee amount.", Toast.LENGTH_SHORT).show()
                                                                } else {
                                                                    val nextFees = currentBundle.institute.classDefaultFees.toMutableMap()
                                                                    nextFees[openGrade.trim().lowercase()] = amount
                                                                    commitMutation(
                                                                        type = "UPDATE_INSTITUTE",
                                                                        payload = mapOf("classDefaultFees" to nextFees),
                                                                        notice = "Default fee saved for $openGrade (Rs ${amount.toInt()})."
                                                                    )
                                                                    classDefaultFeeSavedFor = openGrade
                                                                }
                                                            },
                                                            colors = ButtonDefaults.buttonColors(containerColor = ForestGreen)
                                                        ) {
                                                            Text("Save Fee", color = WarmCream)
                                                        }
                                                    }
                                                    if (classDefaultFeeSavedFor == openGrade) {
                                                        Text(
                                                            "Saved as the default monthly fee for $openGrade.",
                                                            style = MaterialTheme.typography.labelSmall,
                                                            color = ForestGreen
                                                        )
                                                    }
                                                }
                                            }
                                        }
                                        item {
                                            Row(
                                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                                modifier = Modifier.fillMaxWidth()
                                            ) {
                                                Button(
                                                    onClick = { openSectionCreator(openGrade) },
                                                    colors = ButtonDefaults.buttonColors(containerColor = ForestGreen),
                                                    modifier = Modifier.weight(1f)
                                                ) {
                                                    Text("+ Add Section", color = WarmCream)
                                                }
                                                OutlinedButton(
                                                    onClick = {
                                                        openPromoteModal(
                                                            initialTab = if (classSections.isNotEmpty()) "sections" else "classes",
                                                            sectionIds = classSections.map { it.id }.toSet(),
                                                            gradeLevels = setOf(openGrade)
                                                        )
                                                    },
                                                    modifier = Modifier.weight(1f)
                                                ) {
                                                    Text("Promote Class", color = ForestGreen)
                                                }
                                            }
                                        }
                                    }
                                    if (classSections.isEmpty()) {
                                        item {
                                            Card(
                                                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                                                border = BorderStroke(1.dp, HairlineBorder),
                                                shape = RoundedCornerShape(14.dp)
                                            ) {
                                                Column(
                                                    modifier = Modifier.fillMaxWidth().padding(18.dp),
                                                    verticalArrangement = Arrangement.spacedBy(8.dp)
                                                ) {
                                                    Text("No sections in $openGrade yet", fontWeight = FontWeight.SemiBold, color = SlateInk)
                                                    Text(
                                                        "Add your first section (prefilled with Urdu & English subjects) to enroll students and track grades.",
                                                        style = MaterialTheme.typography.bodySmall,
                                                        color = SlateMuted
                                                    )
                                                    if (isAdmin) {
                                                        Button(
                                                            onClick = {
                                                                onSectionCreatedCallback = null
                                                                editingSectionId = null
                                                                clsGradeDraft = openGrade
                                                                clsSectionDraft = "A"
                                                                clsDisplayNameDraft = "$openGrade - A"
                                                                clsDisplayNameManual = false
                                                                clsRoomDraft = ""
                                                                clsYearDraft = defaultClassYearNow()
                                                                clsTeacherIdDraft = ""
                                                                clsSubjectsDraft = DEFAULT_SECTION_SUBJECTS
                                                                clsCustomSubjectDraft = ""
                                                                showSectionDialog = true
                                                            },
                                                            colors = ButtonDefaults.buttonColors(containerColor = ForestGreen)
                                                        ) {
                                                            Text("Add First Section", color = WarmCream)
                                                        }
                                                    }
                                                }
                                            }
                                        }
                                    } else {
                                        items(classSections) { sec ->
                                            val stuCount = currentBundle.students.count { it.classId == sec.id }
                                            val effectiveSubs = getEffectiveSectionSubjects(sec)
                                            val secTeacher = currentBundle.teachers.find { it.id == sec.classTeacherId }
                                            Card(
                                                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                                                border = BorderStroke(1.dp, HairlineBorder),
                                                shape = RoundedCornerShape(14.dp)
                                            ) {
                                                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                                        Column(Modifier.weight(1f)) {
                                                            Text(sec.name, fontWeight = FontWeight.SemiBold, color = SlateInk)
                                                            Text(
                                                                "Room ${sec.room.ifBlank { "—" }}${if (sec.academicYear.isNotBlank()) " · Year ${sec.academicYear}" else ""} · ${secTeacher?.fullName ?: "No class incharge"} · $stuCount students",
                                                                style = MaterialTheme.typography.bodySmall,
                                                                color = SlateMuted
                                                            )
                                                            Text("Subjects (${effectiveSubs.size}): ${effectiveSubs.joinToString(", ")}", style = MaterialTheme.typography.labelSmall, color = ForestGreen)
                                                        }
                                                        if (isAdmin) {
                                                            Row {
                                                                IconButton(onClick = {
                                                                    openPromoteModal(initialTab = "sections", sectionIds = setOf(sec.id))
                                                                }) {
                                                                    Icon(Icons.Default.TrendingUp, contentDescription = "Promote section", tint = ForestGreen)
                                                                }
                                                                IconButton(onClick = {
                                                                    onSectionCreatedCallback = null
                                                                    editingSectionId = sec.id
                                                                    clsGradeDraft = sec.gradeLevel
                                                                    clsSectionDraft = sec.section
                                                                    val autoLabel = "${sec.gradeLevel.trim()} - ${sec.section.trim()}"
                                                                    clsDisplayNameDraft = sec.name.ifBlank { autoLabel }
                                                                    clsDisplayNameManual = sec.name.isNotBlank() && sec.name.trim() != autoLabel
                                                                    clsRoomDraft = sec.room
                                                                    clsYearDraft = sec.academicYear.ifBlank { defaultClassYearNow() }
                                                                    clsTeacherIdDraft = sec.classTeacherId
                                                                    clsSubjectsDraft = effectiveSubs
                                                                    clsCustomSubjectDraft = ""
                                                                    showSectionDialog = true
                                                                }) {
                                                                    Icon(Icons.Default.Edit, contentDescription = "Edit section", tint = ForestGreen)
                                                                }
                                                                IconButton(onClick = {
                                                                    requestConfirmation(
                                                                        title = "Delete Section?",
                                                                        message = "Remove \"${sec.name}\" from $openGrade?",
                                                                        confirmLabel = "Delete",
                                                                        isDestructive = true,
                                                                        type = "DELETE_CLASS",
                                                                        payload = mapOf("id" to sec.id),
                                                                        notice = "Section removed."
                                                                    )
                                                                }) {
                                                                    Icon(Icons.Default.Delete, contentDescription = "Delete section", tint = MaterialTheme.colorScheme.error)
                                                                }
                                                            }
                                                        }
                                                    }
                                                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                                        Button(
                                                            onClick = { managingSectionId = sec.id },
                                                            colors = ButtonDefaults.buttonColors(containerColor = ForestGreen),
                                                            modifier = Modifier.weight(1f)
                                                        ) {
                                                            Text("Students", color = WarmCream)
                                                        }
                                                        if (isAdmin) {
                                                            OutlinedButton(
                                                                onClick = { openStudentEditor(null, sec.id) }
                                                            ) {
                                                                Text("+ Student")
                                                            }
                                                            OutlinedButton(
                                                                onClick = {
                                                                    settingsSection = sec
                                                                    secNameDraft = sec.name
                                                                    secRoomDraft = sec.room
                                                                    secYearDraft = sec.academicYear.ifBlank { defaultClassYearNow() }
                                                                    secTeacherIdDraft = sec.classTeacherId
                                                                    secSubjectsDraft = effectiveSubs
                                                                    secCustomSubjectDraft = ""
                                                                },
                                                                modifier = Modifier.weight(1f)
                                                            ) {
                                                                Text("Subjects & Settings")
                                                            }
                                                        }
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }

                                subTab == 1 -> {
                                    // ALL STUDENTS TAB
                                    item {
                                        Button(
                                            onClick = { openStudentEditor(null) },
                                            colors = ButtonDefaults.buttonColors(containerColor = ForestGreen),
                                            modifier = Modifier.fillMaxWidth()
                                        ) {
                                            Text("+ Add Student", color = WarmCream)
                                        }
                                    }
                                    items(sortStudentsByClassAndRoll(currentBundle.students, currentBundle.classes)) { stu ->
                                        val cls = currentBundle.classes.find { it.id == stu.classId }
                                        val stuPwSet = isPasswordAlreadySet(currentBundle, "student:${stu.id}")
                                        val parPwSet = isPasswordAlreadySet(currentBundle, "parent:${stu.id}")
                                        val classOrGrade = cls?.gradeLevel?.ifBlank { cls.name } ?: stu.section
                                        val stuTempPw = buildStudentTempPassword(classOrGrade, stu.rollNo, stu.fullName)
                                        val parTempPw = buildParentTempPassword(classOrGrade, stu.rollNo, stu.guardianName.ifBlank { "Parent" })

                                        Card(
                                            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                                            border = BorderStroke(1.dp, HairlineBorder),
                                            shape = RoundedCornerShape(14.dp)
                                        ) {
                                            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                                Row(
                                                    modifier = Modifier.fillMaxWidth(),
                                                    horizontalArrangement = Arrangement.SpaceBetween,
                                                    verticalAlignment = Alignment.CenterVertically
                                                ) {
                                                    Column(Modifier.weight(1f)) {
                                                        Text(stu.fullName, fontWeight = FontWeight.SemiBold, color = SlateInk)
                                                        Text(
                                                            "${cls?.name ?: stu.section} · Roll ${stu.rollNo} · Blood: ${stu.bloodGroup.ifBlank { "Not Set" }}",
                                                            style = MaterialTheme.typography.bodySmall,
                                                            color = SlateMuted
                                                        )
                                                    }
                                                    Row {
                                                        IconButton(onClick = { openStudentEditor(stu) }) {
                                                            Icon(Icons.Default.Edit, contentDescription = "Edit", tint = ForestGreen)
                                                        }
                                                        IconButton(onClick = {
                                                            requestConfirmation(
                                                                title = "Delete Student?",
                                                                message = "Remove \"${stu.fullName}\"?",
                                                                confirmLabel = "Delete",
                                                                isDestructive = true,
                                                                type = "DELETE_STUDENT",
                                                                payload = mapOf("id" to stu.id),
                                                                notice = "Student removed."
                                                            )
                                                        }) {
                                                            Icon(Icons.Default.Delete, contentDescription = "Delete", tint = MaterialTheme.colorScheme.error)
                                                        }
                                                    }
                                                }
                                                Row(
                                                    verticalAlignment = Alignment.CenterVertically,
                                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                                ) {
                                                    if (stuPwSet) {
                                                        Text("Student: Password set", style = MaterialTheme.typography.labelSmall, color = ForestGreen)
                                                    } else {
                                                        Text("Student Temp: $stuTempPw", style = MaterialTheme.typography.labelSmall, color = SlateMuted)
                                                        IconButton(onClick = { copyTempPassword(stuTempPw) }, modifier = Modifier.size(22.dp)) {
                                                            Icon(Icons.Default.ContentCopy, contentDescription = "Copy student password", tint = ForestGreen, modifier = Modifier.size(14.dp))
                                                        }
                                                    }
                                                    Spacer(Modifier.width(6.dp))
                                                    if (parPwSet) {
                                                        Text("Parent: Password set", style = MaterialTheme.typography.labelSmall, color = ForestGreen)
                                                    } else {
                                                        Text("Parent Temp: $parTempPw", style = MaterialTheme.typography.labelSmall, color = SlateMuted)
                                                        IconButton(onClick = { copyTempPassword(parTempPw) }, modifier = Modifier.size(22.dp)) {
                                                            Icon(Icons.Default.ContentCopy, contentDescription = "Copy parent password", tint = ForestGreen, modifier = Modifier.size(14.dp))
                                                        }
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }

                                else -> {
                                    // TEACHERS TAB
                                    item {
                                        Button(
                                            onClick = { openTeacherEditor(null) },
                                            colors = ButtonDefaults.buttonColors(containerColor = ForestGreen),
                                            modifier = Modifier.fillMaxWidth()
                                        ) {
                                            Text("+ Add Teacher", color = WarmCream)
                                        }
                                    }
                                    items(currentBundle.teachers) { tch ->
                                        val netPay = max(0.0, tch.baseSalary + tch.allowances - tch.deductions)
                                        val tchTempPw = buildTeacherTempPassword(netPay, tch.fullName)
                                        val tchPwSet = isPasswordAlreadySet(currentBundle, "teacher:${tch.id}")
                                        val assignedSections = currentBundle.classes.filter { it.classTeacherId == tch.id }

                                        Card(
                                            modifier = Modifier.fillMaxWidth().clickable { overviewTeacherId = tch.id },
                                            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                                            border = BorderStroke(1.dp, HairlineBorder),
                                            shape = RoundedCornerShape(14.dp)
                                        ) {
                                            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                                Row(
                                                    modifier = Modifier.fillMaxWidth(),
                                                    horizontalArrangement = Arrangement.SpaceBetween,
                                                    verticalAlignment = Alignment.CenterVertically
                                                ) {
                                                    Column(Modifier.weight(1f)) {
                                                        Text(tch.fullName, fontWeight = FontWeight.SemiBold, color = SlateInk)
                                                        Text("${tch.department} · ${tch.phone}", style = MaterialTheme.typography.bodySmall, color = SlateMuted)
                                                        if (tch.subjects.isNotEmpty()) {
                                                            Text(
                                                                "Subjects: ${tch.subjects.joinToString(", ")}",
                                                                style = MaterialTheme.typography.labelSmall,
                                                                color = SlateMuted
                                                            )
                                                        }
                                                        if (assignedSections.isNotEmpty()) {
                                                            Text(
                                                                "Class Incharge: ${assignedSections.joinToString(", ") { it.name }}",
                                                                style = MaterialTheme.typography.labelSmall,
                                                                color = ForestGreen,
                                                                fontWeight = FontWeight.Medium
                                                            )
                                                        }
                                                    }
                                                    Row {
                                                        IconButton(onClick = { openTeacherEditor(tch) }) {
                                                            Icon(Icons.Default.Edit, contentDescription = "Edit", tint = ForestGreen)
                                                        }
                                                        IconButton(onClick = {
                                                            requestConfirmation(
                                                                title = "Remove Teacher?",
                                                                message = "Remove faculty member \"${tch.fullName}\"?",
                                                                confirmLabel = "Delete",
                                                                isDestructive = true,
                                                                type = "DELETE_TEACHER",
                                                                payload = mapOf("id" to tch.id),
                                                                notice = "Teacher removed."
                                                            )
                                                        }) {
                                                            Icon(Icons.Default.Delete, contentDescription = "Delete", tint = MaterialTheme.colorScheme.error)
                                                        }
                                                    }
                                                }
                                                Row(
                                                    verticalAlignment = Alignment.CenterVertically,
                                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                                ) {
                                                    if (tchPwSet) {
                                                        Text("Password set", style = MaterialTheme.typography.labelSmall, color = ForestGreen, fontWeight = FontWeight.Medium)
                                                    } else {
                                                        Text("Temp: $tchTempPw", style = MaterialTheme.typography.labelSmall, color = SlateMuted)
                                                        IconButton(onClick = { copyTempPassword(tchTempPw) }, modifier = Modifier.size(22.dp)) {
                                                            Icon(Icons.Default.ContentCopy, contentDescription = "Copy teacher password", tint = ForestGreen, modifier = Modifier.size(14.dp))
                                                        }
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
