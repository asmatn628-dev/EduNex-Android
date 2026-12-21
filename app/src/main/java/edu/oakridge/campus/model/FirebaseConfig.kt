package edu.oakridge.campus.model

/**
 * Firebase configuration constants aligned with the web client (src/firebase.ts).
 * Firestore targets the named database "edunex" within project "edunex-d4c6f".
 */
object FirebaseConfig {
    const val PROJECT_ID = "edunex-d4c6f"
    const val APP_ID = "1:94317402652:web:39ed2ce4ac91c8a0601dd9"
    const val API_KEY = "AIzaSyCUPmDnwXcSDDeMcYNmOC_KdSWAmp4Mpos"
    const val AUTH_DOMAIN = "edunex-d4c6f.firebaseapp.com"
    const val STORAGE_BUCKET = "edunex-d4c6f.firebasestorage.app"
    const val MESSAGING_SENDER_ID = "94317402652"
    const val FIRESTORE_DATABASE_ID = "edunex"
    const val OAUTH_CLIENT_ID = "94317402652-36hd12vbgqq1cl4v178jlljki7om2fvk.apps.googleusercontent.com"

    fun firestoreRestBaseUrl(): String =
        "https://firestore.googleapis.com/v1/projects/$PROJECT_ID/databases/$FIRESTORE_DATABASE_ID/documents"
}
