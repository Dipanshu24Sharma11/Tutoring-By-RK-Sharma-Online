package com.tutoringbyrksharma.online

import android.os.Bundle
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import java.io.ByteArrayOutputStream
import android.util.Base64
import android.os.Handler
import android.os.Looper
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.Dp
import com.google.firebase.FirebaseApp
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.ListenerRegistration
import com.google.firebase.firestore.Query
import com.google.firebase.Timestamp
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        FirebaseApp.initializeApp(this)
        setContent { TutoringApp() }
    }

    fun openJitsiMeeting(meetingId: String, roomName: String, asTeacher: Boolean) {
        val safeRoom = roomName.trim()
        if (safeRoom.isEmpty()) return
        val launchMeeting = {
            val intent = Intent(Intent.ACTION_VIEW, Uri.parse("https://meet.jit.si/" + Uri.encode(safeRoom)))
            startActivity(intent)
        }
        if (asTeacher) {
            val startedAt = Date()
            val expiresAt = Date(startedAt.time + 80L * 60L * 1000L)
            FirebaseFirestore.getInstance().collection("meetings").document(meetingId)
                .update(mapOf(
                    "teacherJoined" to true,
                    "startAt" to Timestamp(startedAt),
                    "expiresAt" to Timestamp(expiresAt),
                    "status" to "active"
                ))
                .addOnSuccessListener { launchMeeting() }
        } else {
            launchMeeting()
        }
    }
}

private data class Profile(val uid: String, val name: String, val email: String, val role: String, val status: String = "pending", val batchIds: List<String> = emptyList(), val phone: String = "", val cityCode: String = "", val schoolCode: String = "", val photoBase64: String = "")
private data class FeedItem(val id: String, val title: String, val description: String, val url: String, val batchId: String)
private data class MeetingItem(
    val id: String,
    val title: String,
    val description: String,
    val roomName: String,
    val url: String,
    val batchId: String,
    val teacherJoined: Boolean,
    val expiresAt: Date?,
    val status: String,
    val scheduledAt: Date? = null
) {
    fun isExpired(): Boolean = expiresAt?.time?.let { it <= System.currentTimeMillis() } ?: false
}
private data class ChatItem(val id: String, val name: String, val message: String, val time: String, val uid: String, val deleted: Boolean = false)
private data class BatchItem(val id: String, val name: String, val course: String)
private data class AttendanceItem(val id: String, val batchId: String, val date: String, val status: String)
private data class SubmissionItem(val id: String, val title: String, val assignmentId: String, val answer: String, val status: String, val studentId: String, val studentName: String, val batchId: String, val feedback: String, val createdAtMillis: Long = 0L)

private object Repository {
    val auth: FirebaseAuth = FirebaseAuth.getInstance()
    val db: FirebaseFirestore = FirebaseFirestore.getInstance()

    fun getProfile(uid: String, done: (Profile?, String?) -> Unit) {
        val completed = AtomicBoolean(false)
        val handler = Handler(Looper.getMainLooper())
        val timeout = Runnable {
            if (completed.compareAndSet(false, true)) {
                done(null, "Profile loading timed out. Check your internet connection and try again.")
            }
        }
        handler.postDelayed(timeout, 15000L)

        fun finish(profile: Profile?, error: String?) {
            if (completed.compareAndSet(false, true)) {
                handler.removeCallbacks(timeout)
                done(profile, error)
            }
        }

        db.collection("users").document(uid).get()
            .addOnSuccessListener { doc ->
                if (doc.exists()) {
                    val disabled = doc.getBoolean("disabled") == true || doc.getString("status") == "deactivated"
                    if (disabled) {
                        auth.signOut()
                        finish(null, "This account has been deactivated. Contact the administrator.")
                        return@addOnSuccessListener
                    }
                    val approved = doc.getBoolean("approved") == true || doc.getString("status") == "approved"
                    val status = if (approved) "approved" else (doc.getString("status") ?: "pending")
                    finish(Profile(uid, doc.getString("name") ?: "Student", doc.getString("email") ?: "",
                        doc.getString("role") ?: "student", status,
                        (doc.get("batchIds") as? List<*>)?.filterIsInstance<String>() ?: emptyList(), doc.getString("phone") ?: "", doc.getString("cityCode") ?: "", doc.getString("schoolCode") ?: "", doc.getString("photoBase64") ?: ""), null)
                } else {
                    finish(null, "User profile not found. Ask your administrator for help.")
                }
            }.addOnFailureListener { error ->
                finish(null, error.localizedMessage ?: "Could not load your user profile. Check Firestore access.")
            }
    }

    fun saveProfile(profile: Profile, name: String, phone: String, cityCode: String, schoolCode: String, done: (String?) -> Unit) {
        db.collection("users").document(profile.uid).update(mapOf(
            "name" to name.trim(), "phone" to phone.trim(), "cityCode" to cityCode.trim(),
            "schoolCode" to schoolCode.trim(), "updatedAt" to FieldValue.serverTimestamp()
        )).addOnSuccessListener { done(null) }.addOnFailureListener { done(it.localizedMessage ?: "Could not save profile.") }
    }

    fun uploadProfilePhoto(context: Context, profile: Profile, uri: Uri, done: (String?, String?) -> Unit) {
        try {
            val source = context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it) }
                ?: throw Exception("Could not read the selected image.")
            val scale = minOf(1f, 512f / maxOf(source.width, source.height))
            val bitmap = if (scale < 1f) Bitmap.createScaledBitmap(source,
                (source.width * scale).toInt().coerceAtLeast(1),
                (source.height * scale).toInt().coerceAtLeast(1), true) else source
            val output = ByteArrayOutputStream()
            var quality = 82
            do {
                output.reset()
                bitmap.compress(Bitmap.CompressFormat.JPEG, quality, output)
                quality -= 7
            } while (output.size() > 360 * 1024 && quality >= 40)
            if (output.size() > 360 * 1024) throw Exception("Please choose a smaller image.")
            val encoded = Base64.encodeToString(output.toByteArray(), Base64.NO_WRAP)
            db.collection("users").document(profile.uid).update("photoBase64", encoded)
                .addOnSuccessListener { done(encoded, null) }
                .addOnFailureListener { done(null, it.localizedMessage ?: "Could not save profile photo.") }
        } catch (error: Exception) {
            done(null, error.localizedMessage ?: "Could not process the selected image.")
        }
    }

    fun signIn(email: String, password: String, done: (String?) -> Unit) {
        val completed = AtomicBoolean(false)
        val handler = Handler(Looper.getMainLooper())
        val timeout = Runnable {
            if (completed.compareAndSet(false, true)) {
                done("Sign-in timed out. Check your internet connection and try again.")
            }
        }
        handler.postDelayed(timeout, 20000L)

        auth.signInWithEmailAndPassword(email.trim(), password)
            .addOnSuccessListener {
                if (completed.compareAndSet(false, true)) {
                    handler.removeCallbacks(timeout)
                    done(null)
                }
            }
            .addOnFailureListener { error ->
                if (completed.compareAndSet(false, true)) {
                    handler.removeCallbacks(timeout)
                    done(error.localizedMessage ?: "Sign-in failed. Please check your email and password.")
                }
            }
    }

    fun signUp(name: String, email: String, password: String, done: (String?) -> Unit) {
        auth.createUserWithEmailAndPassword(email.trim(), password)
            .addOnSuccessListener { result ->
                val uid = result.user!!.uid
                val data = mapOf("name" to name.trim(), "email" to email.trim(),
                    "role" to "student", "approved" to false, "status" to "pending",
                    "batchIds" to emptyList<String>(), "createdAt" to FieldValue.serverTimestamp())
                db.collection("users").document(uid).set(data)
                    .addOnSuccessListener { done(null) }.addOnFailureListener { done(it.localizedMessage) }
            }.addOnFailureListener { done(it.localizedMessage) }
    }

    fun createUserAsAdmin(context: Context, name: String, email: String, password: String,
                          requestedRole: String, done: (String?) -> Unit) {
        val secondaryApp = FirebaseApp.getApps(context).firstOrNull { it.name == "AdminUserCreation" }
            ?: FirebaseApp.initializeApp(context, FirebaseApp.getInstance().options, "AdminUserCreation")!!
        val secondaryAuth = FirebaseAuth.getInstance(secondaryApp)

        secondaryAuth.createUserWithEmailAndPassword(email.trim(), password)
            .addOnSuccessListener { result ->
                val uid = result.user?.uid
                if (uid == null) {
                    secondaryAuth.signOut()
                    done("Account was created but its user ID was unavailable.")
                    return@addOnSuccessListener
                }
                // Write the new profile through the currently signed-in admin session.
                // The secondary Auth instance is used only to create the Authentication account.
                val profileData = mapOf(
                    "name" to name.trim(),
                    "email" to email.trim(),
                    "role" to requestedRole,
                    "approved" to true,
                    "status" to "approved",
                    "batchIds" to emptyList<String>(),
                    "createdBy" to (auth.currentUser?.uid ?: ""),
                    "createdAt" to FieldValue.serverTimestamp()
                )
                db.collection("users").document(uid).set(profileData)
                    .addOnSuccessListener {
                        secondaryAuth.signOut()
                        done(null)
                    }.addOnFailureListener { error ->
                        secondaryAuth.currentUser?.delete()
                        secondaryAuth.signOut()
                        done(error.localizedMessage ?: "Could not create the user profile.")
                    }
            }.addOnFailureListener { error ->
                secondaryAuth.signOut()
                done(error.localizedMessage ?: "Could not create account.")
            }
    }

    // Normal app sections must never show the reserved Teachers batch.
    fun observeBatches(profile: Profile, done: (List<BatchItem>) -> Unit, fail: (String) -> Unit): ListenerRegistration {
        val query = when {
            profile.role in listOf("admin", "customer_service") -> db.collection("batches")
            profile.role == "teacher" -> db.collection("batches").whereArrayContains("teacherIds", profile.uid)
            else -> db.collection("batches").whereArrayContains("studentIds", profile.uid)
        }
        return query.addSnapshotListener { snapshot, error ->
            if (error != null) fail(error.localizedMessage ?: "Unable to load batches")
            else done(snapshot?.documents
                ?.filterNot { d ->
                    profile.role != "customer_service" && (
                        d.getString("systemType") == "teachers" ||
                        d.getString("name")?.trim()?.equals("Teachers", ignoreCase = true) == true
                    )
                }
                ?.map { d ->
                    BatchItem(d.id, d.getString("name") ?: "Unnamed batch", d.getString("course") ?: "")
                } ?: emptyList())
        }
    }

    // Community Chat is the only section where teachers can see the Teachers batch.
    fun observeCommunityBatches(profile: Profile, done: (List<BatchItem>) -> Unit, fail: (String) -> Unit): ListenerRegistration {
        val query = when {
            profile.role in listOf("admin", "customer_service") -> db.collection("batches")
            profile.role == "teacher" -> db.collection("batches").whereArrayContains("teacherIds", profile.uid)
            else -> db.collection("batches").whereArrayContains("studentIds", profile.uid)
        }
        return query.addSnapshotListener { snapshot, error ->
            if (error != null) fail(error.localizedMessage ?: "Unable to load community batches")
            else done(snapshot?.documents?.map { d ->
                BatchItem(d.id, d.getString("name") ?: "Unnamed batch", d.getString("course") ?: "")
            } ?: emptyList())
        }
    }

    fun loadBatchStudents(batchId: String, done: (List<Profile>, String?) -> Unit) {
        db.collection("batches").document(batchId).get()
            .addOnSuccessListener { batch ->
                val ids = (batch.get("studentIds") as? List<*>)?.filterIsInstance<String>() ?: emptyList()
                if (ids.isEmpty()) {
                    done(emptyList(), null)
                } else {
                    val profiles = mutableListOf<Profile>()
                    var remaining = ids.size
                    var firstError: String? = null
                    ids.forEach { uid ->
                        db.collection("users").document(uid).get()
                            .addOnSuccessListener { doc ->
                                if (doc.exists()) profiles.add(Profile(
                                    uid, doc.getString("name") ?: "Student", doc.getString("email") ?: "",
                                    doc.getString("role") ?: "student", doc.getString("status") ?: "pending",
                                    (doc.get("batchIds") as? List<*>)?.filterIsInstance<String>() ?: emptyList()
                                ))
                                remaining--
                                if (remaining == 0) done(profiles.sortedBy { it.name.lowercase() }, firstError)
                            }.addOnFailureListener { error ->
                                if (firstError == null) firstError = error.localizedMessage
                                remaining--
                                if (remaining == 0) done(profiles.sortedBy { it.name.lowercase() }, firstError)
                            }
                    }
                }
            }.addOnFailureListener { done(emptyList(), it.localizedMessage) }
    }

    fun observeAttendance(batchId: String, date: String, done: (Map<String, String>) -> Unit,
                         fail: (String) -> Unit): ListenerRegistration {
        val sessionId = "${batchId}_${date}"
        return db.collection("attendance").document(sessionId).collection("students")
            .whereEqualTo("batchId", batchId)
            .addSnapshotListener { snapshot, error ->
                if (error != null) fail(error.localizedMessage ?: "Unable to load attendance")
                else done(snapshot?.documents?.associate { it.id to (it.getString("status") ?: "") } ?: emptyMap())
            }
    }

    fun markAttendance(profile: Profile, batchId: String, date: String, studentUid: String,
                        status: String, done: (String?) -> Unit) {
        val sessionId = "${batchId}_${date}"
        val row = mapOf("batchId" to batchId, "date" to date, "studentId" to studentUid,
            "status" to status, "markedBy" to profile.uid, "updatedAt" to FieldValue.serverTimestamp())
        val write = db.batch()
        write.set(db.collection("attendance").document(sessionId).collection("students").document(studentUid), row)
        write.set(db.collection("users").document(studentUid).collection("attendance").document(sessionId), row)
        write.commit().addOnSuccessListener { done(null) }.addOnFailureListener { done(it.localizedMessage) }
    }

    fun loadBatchTeachers(batchId: String, done: (List<Profile>, String?) -> Unit) {
        db.collection("batches").document(batchId).get()
            .addOnSuccessListener { batch ->
                val ids = (batch.get("teacherIds") as? List<*>)?.filterIsInstance<String>() ?: emptyList()
                if (ids.isEmpty()) { done(emptyList(), null); return@addOnSuccessListener }
                val profiles = mutableListOf<Profile>()
                var remaining = ids.size
                var firstError: String? = null
                ids.forEach { uid ->
                    db.collection("users").document(uid).get()
                        .addOnSuccessListener { doc ->
                            if (doc.exists() && doc.getString("role") == "teacher") profiles.add(Profile(
                                uid, doc.getString("name") ?: "Teacher", doc.getString("email") ?: "",
                                doc.getString("role") ?: "teacher", doc.getString("status") ?: "pending",
                                (doc.get("batchIds") as? List<*>)?.filterIsInstance<String>() ?: emptyList()
                            ))
                            remaining--
                            if (remaining == 0) done(profiles.sortedBy { it.name.lowercase() }, firstError)
                        }.addOnFailureListener { error ->
                            if (firstError == null) firstError = error.localizedMessage
                            remaining--
                            if (remaining == 0) done(profiles.sortedBy { it.name.lowercase() }, firstError)
                        }
                }
            }.addOnFailureListener { done(emptyList(), it.localizedMessage) }
    }

    fun observeTeacherAttendance(batchId: String, date: String, done: (Map<String, String>) -> Unit,
                                 fail: (String) -> Unit): ListenerRegistration {
        val sessionId = "${batchId}_${date}"
        return db.collection("attendance").document(sessionId).collection("teachers")
            .whereEqualTo("batchId", batchId)
            .addSnapshotListener { snapshot, error ->
                if (error != null) fail(error.localizedMessage ?: "Unable to load teacher attendance")
                else done(snapshot?.documents?.associate { it.id to (it.getString("status") ?: "") } ?: emptyMap())
            }
    }

    fun markTeacherAttendance(profile: Profile, batchId: String, date: String, teacherUid: String,
                              status: String, done: (String?) -> Unit) {
        val sessionId = "${batchId}_${date}"
        val row = mapOf("batchId" to batchId, "date" to date, "teacherId" to teacherUid,
            "status" to status, "markedBy" to profile.uid, "updatedAt" to FieldValue.serverTimestamp())
        val write = db.batch()
        write.set(db.collection("attendance").document(sessionId).collection("teachers").document(teacherUid), row)
        write.set(db.collection("users").document(teacherUid).collection("attendance").document(sessionId), row)
        write.commit().addOnSuccessListener { done(null) }.addOnFailureListener { done(it.localizedMessage) }
    }

    fun observeStudentAttendance(uid: String, done: (List<AttendanceItem>) -> Unit,
                                 fail: (String) -> Unit): ListenerRegistration {
        return db.collection("users").document(uid).collection("attendance")
            .orderBy("updatedAt", Query.Direction.DESCENDING)
            .addSnapshotListener { snapshot, error ->
                if (error != null) fail(error.localizedMessage ?: "Unable to load attendance history")
                else done(snapshot?.documents?.map { d ->
                    AttendanceItem(d.id, d.getString("batchId") ?: "", d.getString("date") ?: "",
                        d.getString("status") ?: "")
                } ?: emptyList())
            }
    }

    fun assignUserToBatch(user: Profile, batch: BatchItem, done: (String?) -> Unit) {
        val batchField = if (user.role == "teacher") "teacherIds" else "studentIds"
        val write = db.batch()
        write.update(db.collection("users").document(user.uid), "batchIds", FieldValue.arrayUnion(batch.id))
        write.update(db.collection("batches").document(batch.id), batchField, FieldValue.arrayUnion(user.uid))
        write.commit().addOnSuccessListener { done(null) }.addOnFailureListener { done(it.localizedMessage) }
    }

    fun createBatch(name: String, course: String, done: (String?) -> Unit) {
        db.collection("batches").add(mapOf(
            "name" to name.trim(), "course" to course.trim(),
            "teacherIds" to emptyList<String>(), "studentIds" to emptyList<String>(),
            "createdAt" to FieldValue.serverTimestamp()
        )).addOnSuccessListener { done(null) }.addOnFailureListener { done(it.localizedMessage) }
    }

    fun deleteBatch(batch: BatchItem, done: (String?) -> Unit) {
        db.collection("users").whereArrayContains("batchIds", batch.id).get()
            .addOnSuccessListener { snapshot ->
                val chunks = snapshot.documents.chunked(400)
                fun commitChunk(index: Int) {
                    if (index >= chunks.size) {
                        db.collection("batches").document(batch.id).delete()
                            .addOnSuccessListener { done(null) }
                            .addOnFailureListener { done(it.localizedMessage ?: "Could not delete batch") }
                        return
                    }
                    val write = db.batch()
                    chunks[index].forEach { doc -> write.update(doc.reference, "batchIds", FieldValue.arrayRemove(batch.id)) }
                    write.commit().addOnSuccessListener { commitChunk(index + 1) }
                        .addOnFailureListener { done(it.localizedMessage ?: "Could not update memberships") }
                }
                commitChunk(0)
            }.addOnFailureListener { done(it.localizedMessage ?: "Could not load batch members") }
    }

    fun deleteContent(collection: String, id: String, done: (String?) -> Unit) {
        db.collection(collection).document(id).delete()
            .addOnSuccessListener { done(null) }
            .addOnFailureListener { done(it.localizedMessage ?: "Could not delete item") }
    }

    fun observeFeed(collection: String, profile: Profile, batchId: String, done: (List<FeedItem>) -> Unit, fail: (String) -> Unit): ListenerRegistration {
        val query = if (profile.role == "admin" && batchId.isBlank()) db.collection(collection)
            else if (batchId.isNotBlank()) db.collection(collection).whereEqualTo("batchId", batchId)
            else null
        if (query == null) {
            done(emptyList())
            return object : ListenerRegistration { override fun remove() {} }
        }
        return query.orderBy("createdAt", Query.Direction.DESCENDING)
            .addSnapshotListener { snapshot, error ->
                if (error != null) fail(error.localizedMessage ?: "Unable to load content")
                else done(snapshot?.documents?.map { d -> FeedItem(d.id, d.getString("title") ?: "",
                    d.getString("description") ?: d.getString("subject") ?: "", d.getString("url") ?: "", d.getString("batchId") ?: "") } ?: emptyList())
            }
    }

    fun publish(collection: String, uid: String, batchId: String, title: String, subject: String, description: String,
                url: String, dueDate: String, done: (String?) -> Unit) {
        val data = hashMapOf<String, Any>("title" to title.trim(), "subject" to subject.trim(),
            "description" to description.trim(), "url" to url.trim(),
            "createdAt" to FieldValue.serverTimestamp(), "createdBy" to uid, "batchId" to batchId)
        if (collection == "assignments") data["dueDate"] = dueDate
        db.collection(collection).add(data).addOnSuccessListener { done(null) }
            .addOnFailureListener { done(it.localizedMessage) }
    }

    fun createMeeting(profile: Profile, batchId: String, title: String, description: String, scheduledAt: Date,
                      done: (MeetingItem?, String?) -> Unit) {
        val ref = db.collection("meetings").document()
        val roomName = "RKS" + UUID.randomUUID().toString().replace("-", "").take(18)
        val data = mapOf(
            "title" to title.trim(),
            "subject" to "Live class",
            "description" to description.trim(),
            "url" to "https://meet.jit.si/$roomName",
            "roomName" to roomName,
            "batchId" to batchId,
            "createdBy" to profile.uid,
            "hostUid" to profile.uid,
            "teacherJoined" to false,
            "status" to "scheduled",
            "scheduledAt" to Timestamp(scheduledAt),
            "createdAt" to FieldValue.serverTimestamp()
        )
        ref.set(data).addOnSuccessListener {
            done(MeetingItem(ref.id, title.trim(), description.trim(), roomName,
                "https://meet.jit.si/$roomName", batchId, false, null, "scheduled", scheduledAt), null)
        }.addOnFailureListener { done(null, it.localizedMessage ?: "Could not create meeting") }
    }

    fun observeMeetings(profile: Profile, batchId: String,
                        done: (List<MeetingItem>) -> Unit, fail: (String) -> Unit): ListenerRegistration {
        val query = if (profile.role == "customer_service" && batchId == "*")
            db.collection("meetings")
        else db.collection("meetings").whereEqualTo("batchId", batchId)
        return query.orderBy("createdAt", Query.Direction.DESCENDING)
            .addSnapshotListener { snapshot, error ->
                if (error != null) fail(error.localizedMessage ?: "Unable to load meetings")
                else done(snapshot?.documents?.mapNotNull { d ->
                    val url = d.getString("url") ?: ""
                    val room = d.getString("roomName")
                        ?: url.substringAfterLast("/", "").substringBefore("?")
                    if (room.isBlank()) null else MeetingItem(
                        d.id,
                        d.getString("title") ?: "Live class",
                        d.getString("description") ?: "",
                        room,
                        url,
                        d.getString("batchId") ?: "",
                        d.getBoolean("teacherJoined") == true,
                        d.getTimestamp("expiresAt")?.toDate(),
                        d.getString("status") ?: "scheduled",
                        d.getTimestamp("scheduledAt")?.toDate()
                    )
                } ?: emptyList())
            }
    }


    fun submitAssignment(profile: Profile, assignment: FeedItem, answer: String, done: (String?) -> Unit) {
        val data = mapOf(
            "batchId" to assignment.batchId,
            "studentId" to profile.uid,
            "studentName" to profile.name,
            "assignmentId" to assignment.id,
            "assignmentTitle" to assignment.title,
            "answer" to answer.trim(),
            "status" to "submitted",
            "createdAt" to FieldValue.serverTimestamp(),
            "updatedAt" to FieldValue.serverTimestamp()
        )
        db.collection("submissions").add(data)
            .addOnSuccessListener { done(null) }
            .addOnFailureListener { done(it.localizedMessage ?: "Could not submit assignment") }
    }

    fun observeSubmissions(profile: Profile, done: (List<SubmissionItem>) -> Unit,
                           fail: (String) -> Unit): ListenerRegistration? {
        val base = db.collection("submissions")

        fun toItem(d: com.google.firebase.firestore.DocumentSnapshot): SubmissionItem {
            return SubmissionItem(
                d.id,
                d.getString("assignmentTitle") ?: "Assignment",
                d.getString("assignmentId") ?: "",
                d.getString("answer") ?: "",
                d.getString("status") ?: "submitted",
                d.getString("studentId") ?: "",
                d.getString("studentName") ?: "",
                d.getString("batchId") ?: "",
                d.getString("feedback") ?: "",
                d.getTimestamp("createdAt")?.toDate()?.time ?: 0L
            )
        }

        if (profile.role == "admin") {
            return base.orderBy("createdAt", Query.Direction.DESCENDING)
                .addSnapshotListener { snapshot, error ->
                    if (error != null) fail(error.localizedMessage ?: "Unable to load submissions")
                    else done(snapshot?.documents?.map(::toItem) ?: emptyList())
                }
        }

        if (profile.role == "student") {
            return base.whereEqualTo("studentId", profile.uid)
                .orderBy("createdAt", Query.Direction.DESCENDING)
                .addSnapshotListener { snapshot, error ->
                    if (error != null) fail(error.localizedMessage ?: "Unable to load submissions")
                    else done(snapshot?.documents?.map(::toItem) ?: emptyList())
                }
        }

        // Query each teacher batch separately so each query can satisfy the
        // batch-scoped Firestore access rule.
        val batchIds = profile.batchIds.distinct().take(30)
        if (profile.role != "teacher" || batchIds.isEmpty()) return null

        val listeners = mutableListOf<ListenerRegistration>()
        val submissionsById = mutableMapOf<String, SubmissionItem>()
        val lock = Any()
        batchIds.forEach { batchId ->
            val listener = base.whereEqualTo("batchId", batchId)
                .orderBy("createdAt", Query.Direction.DESCENDING)
                .addSnapshotListener { snapshot, error ->
                    if (error != null) {
                        fail(error.localizedMessage ?: "Unable to load submissions for this batch")
                    } else {
                        synchronized(lock) {
                            submissionsById.entries.removeAll { it.value.batchId == batchId }
                            snapshot?.documents?.forEach { document ->
                                val item = toItem(document)
                                submissionsById[item.id] = item
                            }
                            done(submissionsById.values.sortedByDescending { it.createdAtMillis })
                        }
                    }
                }
            listeners.add(listener)
        }
        return object : ListenerRegistration {
            override fun remove() {
                listeners.forEach { it.remove() }
            }
        }
    }

    fun markSubmissionReviewed(submissionId: String, reviewerUid: String, feedback: String, done: (String?) -> Unit) {
        db.collection("submissions").document(submissionId).update(mapOf(
            "status" to "reviewed", "feedback" to feedback.trim(),
            "reviewedBy" to reviewerUid, "updatedAt" to FieldValue.serverTimestamp()
        )).addOnSuccessListener { done(null) }.addOnFailureListener { done(it.localizedMessage) }
    }

    fun sendMessage(profile: Profile, batchId: String, message: String, done: (String?) -> Unit) {
        db.collection("batchChats").add(mapOf("batchId" to batchId, "uid" to profile.uid,
            "name" to profile.name, "text" to message.trim(), "createdAt" to FieldValue.serverTimestamp()))
            .addOnSuccessListener { done(null) }.addOnFailureListener { done(it.localizedMessage) }
    }

    fun deleteChatForMe(uid: String, messageId: String, done: (String?) -> Unit) {
        db.collection("batchChats").document(messageId)
            .update("hiddenFor", FieldValue.arrayUnion(uid))
            .addOnSuccessListener { done(null) }
            .addOnFailureListener { done(it.localizedMessage ?: "Could not hide message") }
    }

    fun deleteChatForEveryone(messageId: String, done: (String?) -> Unit) {
        // A real document delete makes the message disappear for every member of the batch.
        db.collection("batchChats").document(messageId).delete()
            .addOnSuccessListener { done(null) }
            .addOnFailureListener { done(it.localizedMessage ?: "Could not delete message for everyone") }
    }

    fun observeChat(batchId: String, currentUid: String, done: (List<ChatItem>) -> Unit, fail: (String) -> Unit): ListenerRegistration {
        return db.collection("batchChats").whereEqualTo("batchId", batchId)
            .orderBy("createdAt", Query.Direction.ASCENDING).limit(150)
            .addSnapshotListener { snapshot, error ->
                if (error != null) fail(error.localizedMessage ?: "Chat unavailable")
                else done(snapshot?.documents?.filter { d ->
                    val hiddenFor = (d.get("hiddenFor") as? List<*>)?.filterIsInstance<String>() ?: emptyList()
                    currentUid !in hiddenFor
                }?.map { d ->
                    val time = d.getTimestamp("createdAt")?.toDate()?.let {
                        SimpleDateFormat("hh:mm a", Locale.getDefault()).format(it)
                    } ?: ""
                    ChatItem(d.id, d.getString("name") ?: "Member",
                        d.getString("text") ?: "", time, d.getString("uid") ?: "",
                        d.getBoolean("deleted") == true)
                } ?: emptyList())
            }
    }

    fun setUserBatches(user: Profile, selectedBatchIds: Set<String>, done: (String?) -> Unit) {
        if (user.role !in listOf("teacher", "student")) { done("Only students and teachers can be assigned to batches."); return }
        val field = if (user.role == "teacher") "teacherIds" else "studentIds"
        val write = db.batch()
        write.update(db.collection("users").document(user.uid), "batchIds", selectedBatchIds.toList())
        (user.batchIds.toSet() - selectedBatchIds).forEach { id ->
            write.update(db.collection("batches").document(id), field, FieldValue.arrayRemove(user.uid))
        }
        (selectedBatchIds - user.batchIds.toSet()).forEach { id ->
            write.update(db.collection("batches").document(id), field, FieldValue.arrayUnion(user.uid))
        }
        write.commit().addOnSuccessListener { done(null) }.addOnFailureListener { done(it.localizedMessage) }
    }
}

@Composable
private fun TutoringApp() {
    var profile by remember { mutableStateOf<Profile?>(null) }
    var loading by remember { mutableStateOf(Repository.auth.currentUser != null) }
    var showWelcome by remember { mutableStateOf(Repository.auth.currentUser == null) }
    var dark by remember { mutableStateOf(true) }
    LaunchedEffect(Unit) {
        val uid = Repository.auth.currentUser?.uid
        if (uid == null) loading = false
        else Repository.getProfile(uid) { value, _ -> profile = value; loading = false }
    }
    LaunchedEffect(showWelcome) {
        if (showWelcome) {
            kotlinx.coroutines.delay(2200)
            showWelcome = false
        }
    }
    val premiumLight = lightColorScheme(
        primary = Color(0xFFFFD76A),
        onPrimary = Color(0xFF080808),
        primaryContainer = Color(0xFF3A2C10),
        onPrimaryContainer = Color(0xFFFFE6A0),
        secondary = Color(0xFFFFC94A),
        onSecondary = Color(0xFF080808),
        secondaryContainer = Color(0xFF2A2110),
        onSecondaryContainer = Color(0xFFFFE6A0),
        tertiary = Color(0xFFFFE08A),
        onTertiary = Color(0xFF080808),
        tertiaryContainer = Color(0xFF30240D),
        onTertiaryContainer = Color(0xFFFFE6A0),
        background = Color(0xFF080808),
        onBackground = Color(0xFFFFD76A),
        surface = Color(0xFF121212),
        onSurface = Color(0xFFFFD76A),
        surfaceVariant = Color(0xFF242424),
        onSurfaceVariant = Color(0xFFE8C66A),
        outline = Color(0xFF806B35)
    )
    val premiumDark = darkColorScheme(
        primary = Color(0xFFFFD76A),
        onPrimary = Color(0xFF080808),
        primaryContainer = Color(0xFF3A2C10),
        onPrimaryContainer = Color(0xFFFFE6A0),
        secondary = Color(0xFFFFC94A),
        onSecondary = Color(0xFF080808),
        secondaryContainer = Color(0xFF2A2110),
        onSecondaryContainer = Color(0xFFFFE6A0),
        tertiary = Color(0xFFFFE08A),
        onTertiary = Color(0xFF080808),
        tertiaryContainer = Color(0xFF30240D),
        onTertiaryContainer = Color(0xFFFFE6A0),
        background = Color(0xFF080808),
        onBackground = Color(0xFFFFD76A),
        surface = Color(0xFF121212),
        onSurface = Color(0xFFFFD76A),
        surfaceVariant = Color(0xFF242424),
        onSurfaceVariant = Color(0xFFE8C66A),
        outline = Color(0xFF806B35)
    )
    MaterialTheme(colorScheme = premiumDark) {
        Surface(Modifier.fillMaxSize()) {
            when {
                loading -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator(color = Color(0xFFFFD76A)) }
                showWelcome && profile == null -> WelcomeScreen()
                profile == null -> AuthScreen(
                    onLogin = { email, pass, done ->
                        Repository.signIn(email, pass) { error ->
                            if (error != null) done(error)
                            else {
                                val uid = Repository.auth.currentUser?.uid
                                if (uid == null) done("Login succeeded but the user session was unavailable. Please try again.")
                                else Repository.getProfile(uid) { p, e -> profile = p; done(e ?: if (p == null) "Could not load your account profile." else null) }
                            }
                        }
                    },
                    onRegister = { name, email, pass, done ->
                        Repository.signUp(name, email, pass) { error ->
                            if (error != null) done(error)
                            else {
                                val uid = Repository.auth.currentUser?.uid
                                if (uid == null) done("Account created but the user session was unavailable. Please sign in.")
                                else Repository.getProfile(uid) { p, e -> profile = p; done(e ?: if (p == null) "Could not load your account profile." else null) }
                            }
                        }
                    })
                profile != null && profile!!.status != "approved" -> ApprovalPendingScreen(
                    status = profile!!.status,
                    onRefresh = {
                        Repository.auth.currentUser?.uid?.let { uid ->
                            Repository.getProfile(uid) { value, _ -> profile = value }
                        }
                    },
                    onLogout = { Repository.auth.signOut(); profile = null }
                )
                else -> MainScreen(profile!!, dark, { dark = !dark }, { updated -> profile = updated }) { Repository.auth.signOut(); profile = null }
            }
        }
    }
}

@Composable
private fun ApprovalPendingScreen(status: String, onRefresh: () -> Unit, onLogout: () -> Unit) {
    Column(Modifier.fillMaxSize().padding(28.dp), verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally) {
        Icon(Icons.Default.HourglassTop, null, Modifier.size(58.dp), tint = MaterialTheme.colorScheme.primary)
        Spacer(Modifier.height(16.dp))
        Text(if (status == "rejected") "Account not approved" else "Approval pending",
            style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(8.dp))
        Text(if (status == "rejected")
            "Your registration was not approved. Please contact the administrator."
            else "Your account has been created. An administrator must approve it before you can access the app.")
        Spacer(Modifier.height(20.dp))
        Button(onClick = onRefresh, modifier = Modifier.fillMaxWidth()) { Text("Check approval status") }
        TextButton(onClick = onLogout) { Text("Sign out") }
    }
}

@Composable
private fun WelcomeScreen() {
    val gold = Color(0xFFFFC928)
    val white = Color(0xFFF7F4EC)
    Box(Modifier.fillMaxSize().background(Color.Black)) {
        androidx.compose.foundation.Canvas(Modifier.fillMaxSize()) {
            val w = size.width
            val h = size.height
            val top = androidx.compose.ui.graphics.Path().apply {
                moveTo(0f, 0f); lineTo(w * 0.48f, 0f); lineTo(0f, h * 0.23f); close()
            }
            drawPath(top, gold.copy(alpha = 0.92f))
            val topShade = androidx.compose.ui.graphics.Path().apply {
                moveTo(0f, h * 0.16f); lineTo(w * 0.34f, 0f); lineTo(w * 0.48f, 0f); lineTo(0f, h * 0.29f); close()
            }
            drawPath(topShade, Color(0xFF6D4700))
            val bottom = androidx.compose.ui.graphics.Path().apply {
                moveTo(w, h * 0.76f); lineTo(w, h); lineTo(w * 0.54f, h); close()
            }
            drawPath(bottom, gold.copy(alpha = 0.92f))
            val bottomShade = androidx.compose.ui.graphics.Path().apply {
                moveTo(w, h * 0.84f); lineTo(w, h); lineTo(w * 0.68f, h); close()
            }
            drawPath(bottomShade, Color(0xFF6D4700))
            for (i in 0..45) {
                val x = (i % 9) * w * 0.012f
                val y = (i / 9) * h * 0.012f
                drawCircle(gold.copy(alpha = 0.28f), radius = 1.4f, center = androidx.compose.ui.geometry.Offset(x + 8f, y + 8f))
                drawCircle(gold.copy(alpha = 0.18f), radius = 1.1f, center = androidx.compose.ui.geometry.Offset(w - x - 8f, h - y - 8f))
            }
        }
        Column(
            Modifier.fillMaxSize().padding(horizontal = 24.dp, vertical = 30.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Spacer(Modifier.weight(1.05f))
            Icon(Icons.Default.School, null, Modifier.size(112.dp), tint = gold)
            Icon(Icons.Default.MenuBook, null, Modifier.size(72.dp), tint = white)
            Spacer(Modifier.height(10.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Edu", color = white, style = MaterialTheme.typography.displaySmall, fontWeight = FontWeight.ExtraBold)
                Text("Connect", color = gold, style = MaterialTheme.typography.displaySmall, fontWeight = FontWeight.ExtraBold)
            }
            Spacer(Modifier.height(6.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.width(34.dp).height(1.dp).background(gold))
                Spacer(Modifier.width(10.dp))
                Text("Learn  •  Share  •  Grow", color = white, style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.width(10.dp))
                Box(Modifier.width(34.dp).height(1.dp).background(gold))
            }
            Spacer(Modifier.weight(0.72f))
            Text("Together Towards", color = white, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Medium)
            Text("a Better Future", color = white, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Medium)
            Spacer(Modifier.height(10.dp))
            Box(Modifier.width(150.dp).height(2.dp).background(gold))
            Spacer(Modifier.weight(0.82f))
            Icon(Icons.Default.MenuBook, null, Modifier.size(38.dp), tint = gold)
            Spacer(Modifier.height(8.dp))
            Text("Loading...", color = white, style = MaterialTheme.typography.bodyMedium)
            Spacer(Modifier.height(12.dp))
            Box(Modifier.fillMaxWidth(0.62f).height(7.dp).background(Color.Transparent, androidx.compose.foundation.shape.RoundedCornerShape(8.dp)).border(1.dp, gold, androidx.compose.foundation.shape.RoundedCornerShape(8.dp))) {
                Box(Modifier.fillMaxWidth(0.52f).fillMaxHeight().background(gold, androidx.compose.foundation.shape.RoundedCornerShape(8.dp)))
            }
            Spacer(Modifier.height(18.dp))
        }
    }
}

@Composable
private fun AuthScreen(
    onLogin: (String, String, (String?) -> Unit) -> Unit,
    onRegister: (String, String, String, (String?) -> Unit) -> Unit
) {
    var registering by remember { mutableStateOf(false) }
    var name by remember { mutableStateOf("") }
    var email by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf("") }
    val gold = Color(0xFFFFD76A)
    val white = Color(0xFFF7F4EC)
    val fieldColors = OutlinedTextFieldDefaults.colors(
        focusedTextColor = white,
        unfocusedTextColor = white,
        focusedBorderColor = gold,
        unfocusedBorderColor = Color(0xFF806B35),
        focusedLabelColor = gold,
        unfocusedLabelColor = white,
        cursorColor = gold,
        focusedLeadingIconColor = gold,
        unfocusedLeadingIconColor = white
    )
    Column(
        Modifier.fillMaxSize().padding(horizontal = 24.dp, vertical = 28.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center) {
            Icon(Icons.Default.School, "EduConnect logo", Modifier.size(58.dp), tint = gold)
            Spacer(Modifier.width(8.dp))
            Icon(Icons.Default.MenuBook, "EduConnect learning", Modifier.size(46.dp), tint = white)
        }
        Spacer(Modifier.height(8.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Edu", color = white, style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.ExtraBold)
            Text("Connect", color = gold, style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.ExtraBold)
        }
        Spacer(Modifier.height(8.dp))
        Text(if (registering) "Create your student account" else "Welcome back", color = white)
        Spacer(Modifier.height(24.dp))
        if (registering) OutlinedTextField(
            name, { name = it }, label = { Text("Full name") },
            modifier = Modifier.fillMaxWidth(), colors = fieldColors, singleLine = true
        )
        if (registering) Spacer(Modifier.height(12.dp))
        OutlinedTextField(
            email, { email = it }, label = { Text("Email address") },
            modifier = Modifier.fillMaxWidth(),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email),
            singleLine = true, colors = fieldColors
        )
        Spacer(Modifier.height(12.dp))
        OutlinedTextField(
            password, { password = it }, label = { Text("Password") },
            modifier = Modifier.fillMaxWidth(),
            visualTransformation = PasswordVisualTransformation(),
            singleLine = true, colors = fieldColors
        )
        if (error.isNotBlank()) {
            Spacer(Modifier.height(12.dp))
            Text(error, color = Color(0xFFFF8A80))
        }
        Spacer(Modifier.height(20.dp))
        Button(
            enabled = !busy && email.isNotBlank() && password.length >= 6 && (!registering || name.isNotBlank()),
            modifier = Modifier.fillMaxWidth(),
            colors = ButtonDefaults.buttonColors(containerColor = gold, contentColor = Color(0xFF080808)),
            onClick = {
                busy = true
                val callback: (String?) -> Unit = { result -> busy = false; error = result ?: "" }
                if (registering) onRegister(name, email, password, callback) else onLogin(email, password, callback)
            }
        ) {
            if (busy) CircularProgressIndicator(Modifier.size(20.dp), color = Color(0xFF080808))
            else Text(if (registering) "Create account" else "Sign in", fontWeight = FontWeight.Bold)
        }
        if (!registering) TextButton(enabled = !busy && email.isNotBlank(), onClick = {
            busy = true
            Repository.auth.sendPasswordResetEmail(email.trim())
                .addOnSuccessListener { busy = false; error = "Password reset email sent. Check your inbox." }
                .addOnFailureListener { busy = false; error = it.localizedMessage ?: "Could not send reset email." }
        }) { Text("Forgot password?", color = gold) }
        TextButton(onClick = { registering = !registering; error = "" }) {
            Text(
                if (registering) "Already registered? Sign in" else "New student? Create account",
                color = gold
            )
        }
        Text("Email and password authentication", color = white.copy(alpha = 0.72f), style = MaterialTheme.typography.labelSmall)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun MainScreen(profile: Profile, dark: Boolean, toggleTheme: () -> Unit,
                       onProfileUpdated: (Profile) -> Unit, logout: () -> Unit) {
    val context = LocalContext.current
    var page by remember { mutableStateOf("Home") }
    var publishDialog by remember { mutableStateOf(false) }
    val tabs = if (profile.role == "customer_service") listOf("Home", "Batches", "Meetings", "Community", "More")
        else listOf("Home", "Classes", if (profile.role == "admin") "Materials" else "Assignments",
            if (profile.role == "admin") "Users" else "Community", "More")
    val staff = profile.role == "admin" || profile.role == "teacher"
    Scaffold(topBar = { TopAppBar(title = { Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(Icons.Default.School, "EduConnect logo", Modifier.size(30.dp), tint = MaterialTheme.colorScheme.primary)
        Spacer(Modifier.width(8.dp))
        Column {
            Text("EduConnect", fontWeight = FontWeight.Bold)
            Text(profile.name + " • " + profile.role.uppercase(), style = MaterialTheme.typography.labelSmall)
        }
    } }, actions = { IconButton(onClick = toggleTheme) {
        Icon(if (dark) Icons.Default.LightMode else Icons.Default.DarkMode, "Theme")
    } }) }, bottomBar = {
        NavigationBar { tabs.forEach { tab ->
            val icon = when(tab) {
                "Home" -> Icons.Default.Home
                "Classes" -> Icons.Default.School                "Materials" -> Icons.Default.MenuBook
                "Assignments" -> Icons.Default.Assignment
                "Users" -> Icons.Default.People
                "Community" -> Icons.Default.Forum
                else -> Icons.Default.MoreHoriz
            }
            NavigationBarItem(selected = page == tab || (tab == "More" && page in listOf("Profile","What’s New","Batches","Timetable","Tests","Meetings","Notices","Attendance","Submissions")),
                onClick = { page = tab }, icon = { Icon(icon, tab) }, label = { Text(tab) })
        } }
    }, floatingActionButton = {
        if (staff && page in listOf("Classes","Materials","Assignments","Tests","Notices"))
            FloatingActionButton(onClick = { publishDialog = true }) { Icon(Icons.Default.Add, "Add") }
    }) { padding ->
        Box(Modifier.padding(padding).fillMaxSize()) {
            when(page) {
                "Home" -> Dashboard(profile) { page = it }
                "Service Requests" -> ServiceRequestsScreen(profile)
                "What’s New" -> ReleaseNotesScreen()
                "Classes" -> FeedScreen("Classes", profile)
                "Assignments" -> if (profile.role != "customer_service") FeedScreen("Assignments", profile) { page = "Submissions" } else Dashboard(profile) { page = it }
                "Materials" -> FeedScreen("Materials", profile)
                "Community" -> CommunityScreen(profile)
                "Users" -> UserManagement()
                "More" -> MoreScreen(profile, logout) { page = it }
                "Profile" -> ProfileScreen(profile, onProfileUpdated, logout)
                "Timetable" -> TimetableScreen(profile) { meeting, asTeacher ->
                    (context as? MainActivity)?.openJitsiMeeting(meeting.id, meeting.roomName, asTeacher)
                }
                "Batches" -> BatchScreen(profile)
                "Submissions" -> if (profile.role == "teacher" || profile.role == "admin") SubmissionsScreen(profile) else Dashboard(profile) { page = it }
                "Attendance" -> AttendanceScreen(profile)
                "Meetings" -> MeetingScreen(profile) { meeting, asTeacher ->
                    (context as? MainActivity)?.openJitsiMeeting(meeting.id, meeting.roomName, asTeacher)
                }
                "Tests", "Notices" -> FeedScreen(page, profile)
                else -> Dashboard(profile) { page = it }
            }
        }
    }
    if (publishDialog) PublishDialog(page.lowercase(), profile) { publishDialog = false }
}

@Composable
private fun MoreScreen(profile: Profile, logout: () -> Unit, navigate: (String) -> Unit) {
    val entries = buildList {
        add("Profile" to Icons.Default.Person)
        add("What’s New" to Icons.Default.NewReleases)
        add("Batches" to Icons.Default.Groups)
        if (profile.role !in listOf("admin", "customer_service")) add("Timetable" to Icons.Default.CalendarMonth)
        if (profile.role in listOf("student", "teacher", "customer_service")) add("Service Requests" to Icons.Default.HelpOutline)
        if (profile.role != "customer_service") add("Tests" to Icons.Default.Quiz)
        add("Meetings" to Icons.Default.VideoCall)
        if (profile.role != "customer_service") {
            add("Notices" to Icons.Default.Notifications); add("Attendance" to Icons.Default.EventAvailable)
        }
        if (profile.role == "teacher") add("Submissions" to Icons.Default.FactCheck)
        if (profile.role == "admin") add("Users" to Icons.Default.People)
    }
    LazyColumn(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item { Card(Modifier.fillMaxWidth().clickable { navigate("Profile") }) {
            Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                ProfileAvatar(profile.photoBase64, 56.dp)
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(profile.name, fontWeight = FontWeight.Bold)
                    Text(profile.email, style = MaterialTheme.typography.bodySmall)
                    Text("View profile", color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.labelMedium)
                }
                Icon(Icons.Default.ChevronRight, null)
            }
        } }
        items(entries) { (label, icon) -> Card(Modifier.fillMaxWidth().clickable { navigate(label) }) {
            Row(Modifier.fillMaxWidth().padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(icon, null, tint = MaterialTheme.colorScheme.primary); Spacer(Modifier.width(14.dp))
                Text(label, Modifier.weight(1f)); Icon(Icons.Default.ChevronRight, null)
            }
        } }
        item { OutlinedButton(onClick = logout, modifier = Modifier.fillMaxWidth()) { Icon(Icons.Default.Logout, null); Spacer(Modifier.width(8.dp)); Text("Logout") } }
    }
}

@Composable
private fun ReleaseNotesScreen() {
    val context = LocalContext.current
    val prefs = remember { context.getSharedPreferences("educonnect_release_notes", Context.MODE_PRIVATE) }
    var markedRead by remember { mutableStateOf(prefs.getBoolean("customer_service_update_read", false)) }
    var expanded by remember { mutableStateOf(setOf(0)) }
    val sections = listOf(
        Triple("A dedicated Customer Service role", "A new account type built for support. Admins can create Customer Service accounts from User Management, and the Users area now separates Students, Teachers, Admins and Customer Service.", Icons.Default.SupportAgent),
        Triple("Get help without leaving EduConnect", "Students and teachers can raise support requests in the app. The support team can review requests, reply, and move them through Open, In Progress and Resolved.", Icons.Default.Forum),
        Triple("Safer password recovery", "If you need help signing in, the support team can send a secure password-reset email. Staff cannot view or choose your password.", Icons.Default.LockReset),
        Triple("Clearer account and batch management", "Account categories are easier to browse. Customer Service accounts are kept out of batch assignment, while support staff can view the batches and meetings they need to help users.", Icons.Default.Groups),
        Triple("Role-based access", "Customer Service has access to support areas, batches, meetings and community chat. Assignment content and student submissions remain unavailable to this role.", Icons.Default.AdminPanelSettings),
        Triple("A smoother support experience", "The support workspace is focused on the tools needed to answer questions and follow up on requests, while keeping other app areas separate.", Icons.Default.AutoAwesome)
    )
    LazyColumn(
        modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = Color(0xFF1A160D))) {
                Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Default.AutoAwesome, null, tint = Color(0xFFFFD76A))
                        Spacer(Modifier.width(8.dp))
                        Text("THE LATEST UPDATE", color = Color(0xFFFFD76A), style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold)
                        Spacer(Modifier.weight(1f))
                        if (markedRead) AssistChip(onClick = {}, label = { Text("Read") }, leadingIcon = { Icon(Icons.Default.CheckCircle, null) })
                    }
                    Text("Support just got smarter.", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold, color = Color(0xFFFFD76A))
                    Text("Meet the new Customer Service experience in EduConnect.", color = Color.White.copy(alpha = 0.86f))
                    Text("CUSTOMER SERVICE UPDATE", style = MaterialTheme.typography.labelSmall, color = Color(0xFFE8C66A))
                }
            }
        }
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Explore what’s new", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                Text("${sections.size} updates", color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.labelMedium)
            }
            Text("Tap any card to see the details.", color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
        }
        items(sections.size) { index ->
            val (heading, description, icon) = sections[index]
            val isExpanded = index in expanded
            Card(
                Modifier.fillMaxWidth().clickable {
                    expanded = if (isExpanded) expanded - index else expanded + index
                }
            ) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(icon, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(26.dp))
                        Spacer(Modifier.width(12.dp))
                        Text(heading, modifier = Modifier.weight(1f), fontWeight = FontWeight.SemiBold)
                        Icon(if (isExpanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore, "Expand details")
                    }
                    if (isExpanded) {
                        Text(description, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
                    }
                }
            }
        }
        item {
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.fillMaxWidth().padding(18.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Icon(Icons.Default.CheckCircle, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(32.dp))
                    Text(if (markedRead) "You’re all caught up!" else "That’s the update.")
                    Text("Thanks for learning, sharing and growing with EduConnect.", color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
                    Button(
                        onClick = {
                            prefs.edit().putBoolean("customer_service_update_read", true).apply()
                            markedRead = true
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(Icons.Default.DoneAll, null)
                        Spacer(Modifier.width(8.dp))
                        Text(if (markedRead) "Read • Got it" else "Got it — mark as read")
                    }
                }
            }
            Text("EduConnect • Learn · Share · Grow", modifier = Modifier.fillMaxWidth(), textAlign = androidx.compose.ui.text.style.TextAlign.Center, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.labelSmall)
        }
    }
}

@Composable
private fun ProfileAvatar(data: String, size: Dp, modifier: Modifier = Modifier) {
    val bitmap = remember(data) {
        try {
            if (data.isBlank()) null else {
                val bytes = Base64.decode(data, Base64.DEFAULT)
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.asImageBitmap()
            }
        } catch (_: Exception) { null }
    }
    if (bitmap != null) Image(bitmap, contentDescription = "Profile photo",
        modifier = modifier.size(size), contentScale = ContentScale.Crop)
    else Icon(Icons.Default.AccountCircle, contentDescription = "Profile photo",
        modifier = modifier.size(size), tint = MaterialTheme.colorScheme.primary)
}

@Composable
private fun ProfileScreen(profile: Profile, onProfileUpdated: (Profile) -> Unit, logout: () -> Unit) {
    var name by remember(profile.uid) { mutableStateOf(profile.name) }
    var phone by remember(profile.uid) { mutableStateOf(profile.phone) }
    var city by remember(profile.uid) { mutableStateOf(profile.cityCode) }
    var school by remember(profile.uid) { mutableStateOf(profile.schoolCode) }
    val context = LocalContext.current
    var photo by remember(profile.uid) { mutableStateOf(profile.photoBase64) }
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf("") }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) {
            busy = true
            Repository.uploadProfilePhoto(context, profile, uri) { encoded, error ->
                busy = false
                if (error == null && encoded != null) { photo = encoded; onProfileUpdated(profile.copy(photoBase64 = encoded)); message = "Photo updated." }
                else message = error ?: "Photo upload failed."
            }
        }
    }
    LazyColumn(Modifier.fillMaxSize().padding(18.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item { Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
            ProfileAvatar(photo, 108.dp, Modifier.clickable { picker.launch("image/*") })
            TextButton(onClick = { picker.launch("image/*") }, enabled = !busy) { Text("Add / change profile photo") }
        } }
        item { OutlinedTextField(name, { name = it }, label = { Text("Full name") }, modifier = Modifier.fillMaxWidth(), singleLine = true) }
        item { OutlinedTextField(profile.email, {}, label = { Text("Email (cannot be changed)") }, modifier = Modifier.fillMaxWidth(), enabled = false, singleLine = true) }
        item { OutlinedTextField(phone, { phone = it }, label = { Text("Mobile number") }, modifier = Modifier.fillMaxWidth(), singleLine = true) }
        item { OutlinedTextField(city, { city = it }, label = { Text("City Code") }, modifier = Modifier.fillMaxWidth(), singleLine = true) }
        item { OutlinedTextField(school, { school = it }, label = { Text("School Code") }, modifier = Modifier.fillMaxWidth(), singleLine = true) }
        item {
            if (message.isNotBlank()) Text(message)
            Button(onClick = {
                busy = true
                Repository.saveProfile(profile, name, phone, city, school) { error ->
                    busy = false
                    if (error == null) {
                        onProfileUpdated(profile.copy(name=name.trim(), phone=phone.trim(), cityCode=city.trim(), schoolCode=school.trim(), photoBase64=photo))
                        message = "Profile saved successfully."
                    } else message = error
                }
            }, enabled = !busy && name.isNotBlank(), modifier = Modifier.fillMaxWidth()) {
                if (busy) CircularProgressIndicator(Modifier.size(18.dp)) else Text("Save Profile")
            }
        }
        item { OutlinedButton(onClick = logout, enabled = !busy, modifier = Modifier.fillMaxWidth()) {
            Icon(Icons.Default.Logout, null); Spacer(Modifier.width(8.dp)); Text("Logout")
        } }
    }
}

@Composable
private fun Dashboard(profile: Profile, onNavigate: (String) -> Unit) {
    var batches by remember { mutableStateOf<List<BatchItem>>(emptyList()) }
    var attendance by remember { mutableStateOf<List<AttendanceItem>>(emptyList()) }
    var attendanceError by remember { mutableStateOf("") }

    DisposableEffect(profile.uid, profile.role) {
        val batchListener = Repository.observeBatches(profile, { batches = it }, { })
        val attendanceListener = if (profile.role == "student") {
            Repository.observeStudentAttendance(profile.uid, { attendance = it }, { attendanceError = it })
        } else null
        onDispose {
            batchListener.remove()
            attendanceListener?.remove()
        }
    }

    val presentCount = attendance.count { it.status.equals("Present", true) }
    val absentCount = attendance.count { it.status.equals("Absent", true) }
    val markedCount = presentCount + absentCount
    val attendancePercent = if (markedCount > 0) (presentCount * 100 / markedCount) else -1
    val attendanceMessage = when {
        attendancePercent < 0 -> "Your attendance journey starts with the next class. Stay consistent!"
        attendancePercent >= 90 -> "Amazing consistency! Keep it up — you're setting a great example."
        attendancePercent >= 75 -> "You're building a strong routine. Keep showing up!"
        else -> "Let's get back on track. Every class is a fresh chance to improve."
    }
    val hour = java.util.Calendar.getInstance().get(java.util.Calendar.HOUR_OF_DAY)
    val greeting = when {
        hour < 12 -> "GOOD MORNING"
        hour < 17 -> "GOOD AFTERNOON"
        else -> "GOOD EVENING"
    }

    val sections = buildList {
        if (profile.role != "customer_service") {
            add(Triple("Classes", Icons.Default.School, "Your lessons and class updates"))
            add(Triple("Materials", Icons.Default.MenuBook, "Notes, PDFs and learning links"))
        }
        if (profile.role !in listOf("admin", "customer_service")) add(Triple("Assignments", Icons.Default.Assignment, "Tasks and due dates"))
        if (profile.role != "customer_service") add(Triple("Tests", Icons.Default.Quiz, "Test schedules and details"))
        if (profile.role !in listOf("admin", "customer_service")) add(Triple("Timetable", Icons.Default.CalendarMonth, "Your upcoming class schedule"))
        add(Triple("Meetings", Icons.Default.VideoCall, "Join live learning sessions"))
        add(Triple("Batches", Icons.Default.Groups, "Your assigned learning groups"))
        if (profile.role != "customer_service") {
            add(Triple("Attendance", Icons.Default.EventAvailable, "Attendance and progress"))
            add(Triple("Notices", Icons.Default.Notifications, "Important classroom updates"))
        }
        if (profile.role != "admin") add(Triple("Community", Icons.Default.Forum, "Connect with your classmates"))
        if (profile.role == "admin") add(Triple("Users", Icons.Default.People, "Approve and manage accounts"))
        if (profile.role in listOf("student", "teacher", "admin", "customer_service")) add(Triple("Service Requests", Icons.Default.HelpOutline, "Contact or manage support"))
        if (profile.role == "teacher") add(Triple("Submissions", Icons.Default.FactCheck, "Review student homework"))
    }
    val tileColors = listOf(
        Color(0xFFE7E9FF), Color(0xFFDDF5EF), Color(0xFFFFEBD9),
        Color(0xFFFFE1E8), Color(0xFFE2F0FF), Color(0xFFF0E5FF)
    )
    val tileIcons = listOf(
        Color(0xFF5146D8), Color(0xFF008F87), Color(0xFFCA741F),
        Color(0xFFC34F75), Color(0xFF3279C7), Color(0xFF8452C8)
    )

    LazyColumn(
        Modifier.fillMaxSize().padding(horizontal = 16.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        item {
            Card(
                Modifier.fillMaxWidth(),
                shape = MaterialTheme.shapes.extraLarge,
                colors = CardDefaults.cardColors(containerColor = Color(0xFF111111)),
                elevation = CardDefaults.cardElevation(defaultElevation = 5.dp)
            ) {
                Column(Modifier.fillMaxWidth().padding(22.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(greeting, style = MaterialTheme.typography.labelMedium,
                        color = Color(0xFFFFD76A), fontWeight = FontWeight.Bold)
                    Text("Hey, ${profile.name.substringBefore(" ")}!", style = MaterialTheme.typography.headlineMedium,
                        color = Color(0xFFFFD76A), fontWeight = FontWeight.ExtraBold)
                    Text(
                        if (profile.role == "teacher") "Your classroom is ready. Let's make today count."
                        else if (profile.role == "admin") "Your learning platform is ready to manage."
                        else if (profile.role == "customer_service") "Your support desk is ready to help the EduConnect community."
                        else "Small steps every day lead to big achievements.",
                        color = Color(0xFFE8D9A8), style = MaterialTheme.typography.bodyMedium
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Surface(color = Color(0xFF3A2C10), shape = MaterialTheme.shapes.large) {
                            Text(profile.role.replaceFirstChar { it.uppercase() }, modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                                color = Color.White, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
                        }
                        Surface(color = Color(0xFF242018), shape = MaterialTheme.shapes.large) {
                            Text("${batches.size} ${if (batches.size == 1) "batch" else "batches"}",
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                                color = Color.White, style = MaterialTheme.typography.labelMedium)
                        }
                    }
                }
            }
        }

        if (profile.role == "student") item {
            Card(
                Modifier.fillMaxWidth(),
                shape = MaterialTheme.shapes.extraLarge,
                colors = CardDefaults.cardColors(containerColor =
                    if (attendancePercent >= 90) Color(0xFFDDF5EA)
                    else if (attendancePercent >= 75) Color(0xFFE4F0FF)
                    else if (attendancePercent >= 0) Color(0xFFFFEAD9)
                    else Color(0xFFEDEAFF))
            ) {
                Row(Modifier.fillMaxWidth().padding(18.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                        Text("YOUR ATTENDANCE", color = Color(0xFF5146D8),
                            style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
                        Text(if (attendancePercent >= 0) "$attendancePercent% attendance" else "Your progress starts here",
                            style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.ExtraBold,
                            color = Color(0xFF25234A))
                        Text(
                            if (attendanceError.isNotBlank()) "Attendance insight is temporarily unavailable."
                            else attendanceMessage,
                            style = MaterialTheme.typography.bodySmall, color = Color(0xFF514F68)
                        )
                    }
                    Box(contentAlignment = Alignment.Center) {
                        Surface(
                            modifier = Modifier.size(74.dp),
                            shape = MaterialTheme.shapes.extraLarge,
                            color = Color(0xFFFFFFFF)
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    if (attendancePercent >= 90) Icons.Default.EmojiEvents
                                    else if (attendancePercent >= 75) Icons.Default.TrendingUp
                                    else Icons.Default.Favorite,
                                    contentDescription = null, tint = Color(0xFF5146D8),
                                    modifier = Modifier.size(34.dp)
                                )
                            }
                        }
                    }
                }
            }
        }

        item {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Card(Modifier.weight(1f), colors = CardDefaults.cardColors(containerColor = Color(0xFFE2F0FF))) {
                    Column(Modifier.padding(15.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                        Icon(Icons.Default.Groups, null, tint = Color(0xFF3279C7), modifier = Modifier.size(23.dp))
                        Text(batches.size.toString(), style = MaterialTheme.typography.headlineSmall,
                            color = Color(0xFF183E68), fontWeight = FontWeight.ExtraBold)
                        Text("My batches", color = Color(0xFF365B7C), style = MaterialTheme.typography.labelMedium)
                    }
                }
                if (profile.role == "student") {
                    Card(Modifier.weight(1f), colors = CardDefaults.cardColors(containerColor = Color(0xFFFFEBD9))) {
                        Column(Modifier.padding(15.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                            Icon(Icons.Default.EventAvailable, null, tint = Color(0xFFCA741F), modifier = Modifier.size(23.dp))
                            Text(if (attendancePercent >= 0) "$presentCount/$markedCount" else "—",
                                style = MaterialTheme.typography.headlineSmall, color = Color(0xFF74400F),
                                fontWeight = FontWeight.ExtraBold)
                            Text("Classes present", color = Color(0xFF80552D), style = MaterialTheme.typography.labelMedium)
                        }
                    }
                } else {
                    Card(Modifier.weight(1f), colors = CardDefaults.cardColors(containerColor = Color(0xFFDDF5EF))) {
                        Column(Modifier.padding(15.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                            Icon(Icons.Default.AutoAwesome, null, tint = Color(0xFF008F87), modifier = Modifier.size(23.dp))
                            Text("Let's go!", style = MaterialTheme.typography.headlineSmall,
                                color = Color(0xFF005D57), fontWeight = FontWeight.ExtraBold)
                            Text("Make today count", color = Color(0xFF276B65), style = MaterialTheme.typography.labelMedium)
                        }
                    }
                }
            }
        }

        item {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Your learning space", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                    Text("Everything you need, one tap away", style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Icon(Icons.Default.Widgets, null, tint = MaterialTheme.colorScheme.primary)
            }
        }
        items(sections.chunked(2)) { pair ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                pair.forEach { section ->
                    val index = sections.indexOf(section)
                    val (label, icon, subtitle) = section
                    Card(
                        Modifier.weight(1f).height(148.dp).clickable { onNavigate(label) },
                        shape = MaterialTheme.shapes.large,
                        colors = CardDefaults.cardColors(containerColor = tileColors[index % tileColors.size]),
                        elevation = CardDefaults.cardElevation(defaultElevation = 2.dp)
                    ) {
                        Column(Modifier.fillMaxSize().padding(15.dp), verticalArrangement = Arrangement.SpaceBetween) {
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically) {
                                Surface(shape = MaterialTheme.shapes.medium, color = Color.White.copy(alpha = 0.82f)) {
                                    Icon(icon, contentDescription = null, modifier = Modifier.padding(8.dp).size(23.dp),
                                        tint = tileIcons[index % tileIcons.size])
                                }
                                Icon(Icons.Default.ArrowOutward, contentDescription = "Open $label",
                                    tint = Color(0xFF68647B), modifier = Modifier.size(18.dp))
                            }
                            Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                Text(label, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold,
                                    color = Color(0xFF25233D))
                                Text(subtitle, style = MaterialTheme.typography.bodySmall,
                                    color = Color(0xFF5E5A70), maxLines = 2)
                            }
                        }
                    }
                }
                if (pair.size == 1) Spacer(Modifier.weight(1f))
            }
        }

        item {
            Card(
                Modifier.fillMaxWidth().clickable { onNavigate(if (profile.role == "teacher") "Submissions" else "Community") },
                shape = MaterialTheme.shapes.large,
                colors = CardDefaults.cardColors(containerColor = Color(0xFFF0E5FF))
            ) {
                Row(Modifier.padding(17.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(if (profile.role == "teacher") Icons.Default.FactCheck else Icons.Default.Forum,
                        null, tint = Color(0xFF8452C8), modifier = Modifier.size(28.dp))
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(if (profile.role == "teacher") "Review student progress" else "Stay connected",
                            fontWeight = FontWeight.Bold, color = Color(0xFF39235F))
                        Text(if (profile.role == "teacher") "Check homework and leave helpful feedback."
                            else "Your community is a place to learn together.",
                            style = MaterialTheme.typography.bodySmall, color = Color(0xFF66527F))
                    }
                    Icon(Icons.Default.ChevronRight, null, tint = Color(0xFF8452C8))
                }
            }
        }
    }
}

@Composable
private fun BatchScreen(profile: Profile) {
    var batches by remember { mutableStateOf<List<BatchItem>>(emptyList()) }
    var error by remember { mutableStateOf("") }
    var showCreate by remember { mutableStateOf(false) }
    var deletingBatch by remember { mutableStateOf<BatchItem?>(null) }
    var deleting by remember { mutableStateOf(false) }
    DisposableEffect(profile.uid) {
        val listener = Repository.observeBatches(profile, { batches = it }, { error = it })
        onDispose { listener.remove() }
    }
    Column(Modifier.fillMaxSize().padding(16.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(if (profile.role == "customer_service") "All Batches" else "My Batches",
                    style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                Text(if (profile.role == "customer_service") "${batches.size} total batches" else "${batches.size} assigned batches",
                    style = MaterialTheme.typography.bodySmall)
            }
            if (profile.role == "admin") Button(onClick = { showCreate = true }) {
                Icon(Icons.Default.Add, contentDescription = null)
                Spacer(Modifier.width(6.dp))
                Text("Create")
            }
        }
        if (error.isNotBlank()) Text(error, color = MaterialTheme.colorScheme.error)
        if (batches.isEmpty()) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text(if (profile.role == "admin") "Create your first batch." else "No batch has been assigned to your account yet.")
            }
        } else LazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            items(batches) { batch ->
                Card(Modifier.fillMaxWidth()) {
                    Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Default.Groups, null, tint = MaterialTheme.colorScheme.primary)
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            Text(batch.name, fontWeight = FontWeight.Bold)
                            if (batch.course.isNotBlank()) Text(batch.course, style = MaterialTheme.typography.bodySmall)
                        }
                        if (profile.role == "admin") TextButton(onClick = { deletingBatch = batch }) { Text("Delete") }
                    }
                }
            }
        }
    }
    val batchToDelete = deletingBatch
    if (batchToDelete != null) AlertDialog(
        onDismissRequest = { if (!deleting) deletingBatch = null },
        title = { Text("Delete batch?") },
        text = { Text("Remove ${batchToDelete.name} and detach it from assigned users? Existing learning records will be kept.") },
        confirmButton = { TextButton(enabled = !deleting, onClick = {
            deleting = true
            Repository.deleteBatch(batchToDelete) { result ->
                deleting = false
                if (result == null) deletingBatch = null else error = result
            }
        }) { Text(if (deleting) "Deleting…" else "Delete") } },
        dismissButton = { TextButton(enabled = !deleting, onClick = { deletingBatch = null }) { Text("Cancel") } }
    )
    if (showCreate) {
        var name by remember { mutableStateOf("") }
        var course by remember { mutableStateOf("") }
        var saving by remember { mutableStateOf(false) }
        AlertDialog(
            onDismissRequest = { if (!saving) showCreate = false },
            title = { Text("Create batch") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(name, { name = it }, label = { Text("Batch name") }, singleLine = true)
                    OutlinedTextField(course, { course = it }, label = { Text("Course / subject") }, singleLine = true)
                    if (error.isNotBlank()) Text(error, color = MaterialTheme.colorScheme.error)
                }
            },
            confirmButton = {
                TextButton(enabled = !saving && name.isNotBlank(), onClick = {
                    saving = true
                    Repository.createBatch(name, course) { result ->
                        saving = false
                        if (result == null) { showCreate = false; error = "" } else error = result
                    }
                }) { Text(if (saving) "Saving…" else "Create") }
            },
            dismissButton = { TextButton(onClick = { showCreate = false }) { Text("Cancel") } }
        )
    }
}

@Composable
private fun AttendanceScreen(profile: Profile) {
    val today = remember { SimpleDateFormat("yyyy-MM-dd", Locale.getDefault()).format(java.util.Date()) }
    var batches by remember { mutableStateOf<List<BatchItem>>(emptyList()) }
    var selectedBatchId by remember { mutableStateOf("") }
    var batchMenu by remember { mutableStateOf(false) }
    var students by remember { mutableStateOf<List<Profile>>(emptyList()) }
    var isTeachersBatch by remember { mutableStateOf(false) }
    var attendance by remember { mutableStateOf<Map<String, String>>(emptyMap()) }
    var history by remember { mutableStateOf<List<AttendanceItem>>(emptyList()) }
    var error by remember { mutableStateOf("") }
    var savingUid by remember { mutableStateOf("") }

    DisposableEffect(profile.uid) {
        val batchListener = Repository.observeBatches(profile, { loaded ->
            batches = loaded
            if (selectedBatchId.isBlank()) selectedBatchId = loaded.firstOrNull()?.id ?: ""
        }, { error = it })
        val historyListener = if (profile.role == "student") Repository.observeStudentAttendance(profile.uid,
            { history = it }, { error = it }) else null
        onDispose { batchListener.remove(); historyListener?.remove() }
    }

    if (profile.role != "student") {
        DisposableEffect(selectedBatchId, today) {
            if (selectedBatchId.isBlank()) {
                students = emptyList()
                attendance = emptyMap()
                onDispose { }
            } else {
                val selectedBatch = batches.firstOrNull { it.id == selectedBatchId }
                isTeachersBatch = selectedBatch?.name?.trim()?.equals("Teachers", ignoreCase = true) == true
                val loadMembers: (List<Profile>, String?) -> Unit = { loaded, loadError ->
                    students = loaded
                    if (loadError != null) error = loadError
                }
                if (isTeachersBatch) Repository.loadBatchTeachers(selectedBatchId, loadMembers)
                else Repository.loadBatchStudents(selectedBatchId, loadMembers)
                val listener = if (isTeachersBatch)
                    Repository.observeTeacherAttendance(selectedBatchId, today, { attendance = it }, { error = it })
                else Repository.observeAttendance(selectedBatchId, today, { attendance = it }, { error = it })
                onDispose { listener.remove() }
            }
        }
    }

    Column(Modifier.fillMaxSize().padding(16.dp)) {
        Text("Attendance", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
        Text(if (profile.role == "student") "Your attendance history" else if (isTeachersBatch) "Teacher attendance • $today" else "Mark attendance • $today",
            style = MaterialTheme.typography.bodySmall)
        if (profile.role == "student") {
            if (history.isEmpty()) Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text("No attendance records yet.")
            } else LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                items(history) { item ->
                    Card(Modifier.fillMaxWidth()) {
                        Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(item.date, fontWeight = FontWeight.Bold)
                                Text(item.batchId, style = MaterialTheme.typography.bodySmall)
                            }
                            AssistChip(onClick = {}, label = { Text(item.status) })
                        }
                    }
                }
            }
        } else {
            Box {
                OutlinedButton(onClick = { batchMenu = true }, modifier = Modifier.fillMaxWidth()) {
                    Text(batches.firstOrNull { it.id == selectedBatchId }?.name ?: "Select batch")
                }
                DropdownMenu(expanded = batchMenu, onDismissRequest = { batchMenu = false }) {
                    batches.forEach { batch ->
                        DropdownMenuItem(text = { Text(batch.name) }, onClick = {
                            selectedBatchId = batch.id
                            batchMenu = false
                        })
                    }
                }
            }
            if (error.isNotBlank()) Text(error, color = MaterialTheme.colorScheme.error)
            if (students.isEmpty()) {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text(if (isTeachersBatch) "No teachers found in the Teachers batch." else "No students found in this batch.")
                }
            } else LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                items(students) { student ->
                    val status = attendance[student.uid] ?: "Not marked"
                    Card(Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(12.dp)) {
                            Text(student.name, fontWeight = FontWeight.Bold)
                            Text(status, style = MaterialTheme.typography.bodySmall)
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Button(enabled = savingUid != student.uid && status != "Present",
                                    onClick = {
                                        savingUid = student.uid
                                        if (isTeachersBatch) Repository.markTeacherAttendance(profile, selectedBatchId, today, student.uid, "Present") {
                                            savingUid = ""
                                            if (it != null) error = it
                                        } else Repository.markAttendance(profile, selectedBatchId, today, student.uid, "Present") {
                                            savingUid = ""
                                            if (it != null) error = it
                                        }
                                    }) { Text("Present") }
                                OutlinedButton(enabled = savingUid != student.uid && status != "Absent",
                                    onClick = {
                                        savingUid = student.uid
                                        if (isTeachersBatch) Repository.markTeacherAttendance(profile, selectedBatchId, today, student.uid, "Absent") {
                                            savingUid = ""
                                            if (it != null) error = it
                                        } else Repository.markAttendance(profile, selectedBatchId, today, student.uid, "Absent") {
                                            savingUid = ""
                                            if (it != null) error = it
                                        }
                                    }) { Text("Absent") }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun FeedScreen(page: String, profile: Profile, onViewSubmissions: (() -> Unit)? = null) {
    val collection = when (page) { "Classes" -> "classes"; "Materials" -> "materials"; "Assignments" -> "assignments"; "Tests" -> "tests"; "Meetings" -> "meetings"; else -> "notices" }
    var batches by remember { mutableStateOf<List<BatchItem>>(emptyList()) }
    var selectedBatchId by remember { mutableStateOf("") }
    var entries by remember { mutableStateOf<List<FeedItem>>(emptyList()) }
    var error by remember { mutableStateOf("") }
    var submitting by remember { mutableStateOf<FeedItem?>(null) }
    var deletingEntry by remember { mutableStateOf<FeedItem?>(null) }
    DisposableEffect(profile.uid, profile.role) {
        val listener = Repository.observeBatches(profile, { loaded ->
            batches = loaded
            if (profile.role == "customer_service") {
                selectedBatchId = "*"
            } else if (selectedBatchId.isBlank() || loaded.none { it.id == selectedBatchId }) {
                selectedBatchId = loaded.firstOrNull()?.id ?: ""
            }
        }, { error = it })
        onDispose { listener.remove() }
    }
    DisposableEffect(collection, profile.uid, selectedBatchId) {
        if (profile.role == "admin" && selectedBatchId.isBlank()) {
            val listener = Repository.observeFeed(collection, profile, "", { entries = it }, { error = it })
            onDispose { listener.remove() }
        } else if (selectedBatchId.isNotBlank()) {
            val listener = Repository.observeFeed(collection, profile, selectedBatchId, { entries = it }, { error = it })
            onDispose { listener.remove() }
        } else {
            entries = emptyList()
            onDispose { }
        }
    }
    Column(Modifier.fillMaxSize()) {
        if (page == "Assignments" && profile.role == "teacher" && onViewSubmissions != null) {
            OutlinedButton(onClick = onViewSubmissions, modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 6.dp)) {
                Icon(Icons.Default.FactCheck, contentDescription = null)
                Spacer(Modifier.width(8.dp))
                Text("View student submissions by batch")
            }
        }
        if (batches.isNotEmpty()) {
            var expanded by remember { mutableStateOf(false) }
            Box(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 8.dp)) {
                OutlinedButton(onClick = { expanded = true }, modifier = Modifier.fillMaxWidth()) {
                    Text(batches.firstOrNull { it.id == selectedBatchId }?.name ?: "Select batch")
                }
                DropdownMenu(expanded, { expanded = false }) {
                    batches.forEach { batch ->
                        DropdownMenuItem(text = { Text(batch.name) }, onClick = {
                            selectedBatchId = batch.id
                            expanded = false
                        })
                    }
                }
            }
        } else if (profile.role != "admin") {
            Text("No batch is assigned to this account.", Modifier.padding(16.dp))
        }
        when {
            error.isNotBlank() -> Text(error, Modifier.padding(18.dp), color = MaterialTheme.colorScheme.error)
            entries.isEmpty() -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { Text("No " + page.lowercase() + " published for this batch yet.") }
            else -> LazyColumn(Modifier.weight(1f).fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                items(entries) { item ->
                    Card(Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(16.dp)) {
                            Text(item.title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                            Text(item.description)
                            if (item.url.isNotBlank()) Text(item.url, style = MaterialTheme.typography.bodySmall)
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                                if (page == "Assignments" && profile.role == "student") TextButton(onClick = { submitting = item }) { Text("Submit answer") }
                                if ((profile.role == "admin" || profile.role == "teacher") && page in listOf("Assignments", "Materials")) TextButton(onClick = { deletingEntry = item }) { Text("Delete") }
                            }
                        }
                    }
                }
            }
        }
    }
    val entryToDelete = deletingEntry
    if (entryToDelete != null) AlertDialog(
        onDismissRequest = { deletingEntry = null },
        title = { Text("Delete item?") },
        text = { Text("Delete ${entryToDelete.title}? This action cannot be undone.") },
        confirmButton = { TextButton(onClick = {
            Repository.deleteContent(collection, entryToDelete.id) { result ->
                if (result == null) deletingEntry = null else error = result
            }
        }) { Text("Delete") } },
        dismissButton = { TextButton(onClick = { deletingEntry = null }) { Text("Cancel") } }
    )
    val selected = submitting
    if (selected != null) SubmissionDialog(profile, selected, { submitting = null }) { message -> error = message ?: "" }
}


@Composable
private fun TimetableScreen(profile: Profile, onJoin: (MeetingItem, Boolean) -> Unit) {
    var batches by remember { mutableStateOf<List<BatchItem>>(emptyList()) }
    var batchId by remember { mutableStateOf("") }
    var meetings by remember { mutableStateOf<List<MeetingItem>>(emptyList()) }
    var error by remember { mutableStateOf("") }
    var monthOffset by remember { mutableIntStateOf(0) }
    var selectedDay by remember { mutableIntStateOf(java.util.Calendar.getInstance().get(java.util.Calendar.DAY_OF_MONTH)) }
    val staff = profile.role == "admin" || profile.role == "teacher"
    val month = remember(monthOffset) { java.util.Calendar.getInstance().apply {
        set(java.util.Calendar.DAY_OF_MONTH, 1); add(java.util.Calendar.MONTH, monthOffset)
    } }
    val year = month.get(java.util.Calendar.YEAR)
    val monthNum = month.get(java.util.Calendar.MONTH)
    val monthName = SimpleDateFormat("MMMM yyyy", Locale.getDefault()).format(month.time)
    val countDays = month.getActualMaximum(java.util.Calendar.DAY_OF_MONTH)
    val offset = month.get(java.util.Calendar.DAY_OF_WEEK) - java.util.Calendar.SUNDAY
    val cells: List<Int?> = (0 until offset).map { null } + (1..countDays).map { it }
    val date = java.util.Calendar.getInstance().apply {
        set(year, monthNum, selectedDay.coerceIn(1, countDays), 0, 0, 0)
        set(java.util.Calendar.MILLISECOND, 0)
    }.time
    val dateKey = SimpleDateFormat("yyyy-MM-dd", Locale.getDefault()).format(date)
    val todayKey = SimpleDateFormat("yyyy-MM-dd", Locale.getDefault()).format(Date())
    DisposableEffect(profile.uid, profile.role) {
        val l = Repository.observeBatches(profile, { list ->
            batches = list
            if (batchId.isBlank() || list.none { it.id == batchId }) batchId = list.firstOrNull()?.id ?: ""
        }, { error = it })
        onDispose { l.remove() }
    }
    DisposableEffect(batchId) {
        if (batchId.isBlank()) { meetings = emptyList(); onDispose { } }
        else {
            val l = Repository.observeMeetings(profile, batchId, { meetings = it }, { error = it })
            onDispose { l.remove() }
        }
    }
    val marked = meetings.mapNotNull { it.scheduledAt?.let { d ->
        SimpleDateFormat("yyyy-MM-dd", Locale.getDefault()).format(d)
    } }.toSet()
    val todays = meetings.filter { it.scheduledAt?.let {
        SimpleDateFormat("yyyy-MM-dd", Locale.getDefault()).format(it) == dateKey
    } ?: false }.sortedBy { it.scheduledAt }

    LazyColumn(Modifier.fillMaxSize().padding(14.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item {
            Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer)) {
                Column(Modifier.padding(18.dp)) {
                    Text("YOUR TIMETABLE", color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold,
                        style = MaterialTheme.typography.labelMedium)
                    Text("Class Calendar", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                    Text("See your scheduled classes, dates and start times.")
                }
            }
        }
        if (batches.isNotEmpty()) item {
            var expanded by remember { mutableStateOf(false) }
            Box {
                OutlinedButton(onClick = { expanded = true }, modifier = Modifier.fillMaxWidth()) {
                    Text(batches.firstOrNull { it.id == batchId }?.name ?: "Select batch")
                    Spacer(Modifier.weight(1f)); Icon(Icons.Default.ExpandMore, null)
                }
                DropdownMenu(expanded, { expanded = false }) {
                    batches.forEach { b -> DropdownMenuItem(text = { Text(b.name) }, onClick = { batchId = b.id; expanded = false }) }
                }
            }
        }
        item {
            Card(Modifier.fillMaxWidth(), elevation = CardDefaults.cardElevation(3.dp)) {
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        IconButton(onClick = { monthOffset--; selectedDay = 1 }) { Icon(Icons.Default.ChevronLeft, "Previous month") }
                        Text(monthName, Modifier.weight(1f), textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                            style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                        IconButton(onClick = { monthOffset++; selectedDay = 1 }) { Icon(Icons.Default.ChevronRight, "Next month") }
                    }
                    Row(Modifier.fillMaxWidth()) {
                        listOf("Sun","Mon","Tue","Wed","Thu","Fri","Sat").forEach {
                            Text(it.take(1), Modifier.weight(1f), textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                                color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                    cells.chunked(7).forEach { week ->
                        Row(Modifier.fillMaxWidth()) {
                            week.forEach { day ->
                                Box(Modifier.weight(1f).aspectRatio(1f).padding(2.dp), contentAlignment = Alignment.Center) {
                                    if (day != null) {
                                        val key = "%04d-%02d-%02d".format(Locale.US, year, monthNum + 1, day)
                                        val selected = day == selectedDay
                                        Surface(
                                            Modifier.fillMaxSize().clickable { selectedDay = day },
                                            shape = MaterialTheme.shapes.medium,
                                            color = if (selected) MaterialTheme.colorScheme.primary
                                                else if (key == todayKey) MaterialTheme.colorScheme.secondaryContainer
                                                else MaterialTheme.colorScheme.surface
                                        ) {
                                            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                                                Text(day.toString(), fontWeight = if (selected || key == todayKey) FontWeight.Bold else FontWeight.Normal,
                                                    color = if (selected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface)
                                                if (key in marked) Surface(Modifier.size(5.dp), shape = MaterialTheme.shapes.small,
                                                    color = if (selected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.tertiary) {}
                                            }
                                        }
                                    }
                                }
                            }
                            repeat(7 - week.size) { Spacer(Modifier.weight(1f)) }
                        }
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("• Scheduled class", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.tertiary)
                        Spacer(Modifier.weight(1f))
                        TextButton(onClick = {
                            val c = java.util.Calendar.getInstance()
                            monthOffset = 0; selectedDay = c.get(java.util.Calendar.DAY_OF_MONTH)
                        }) { Text("Today") }
                    }
                }
            }
        }
        item {
            Text(SimpleDateFormat("EEEE, d MMMM", Locale.getDefault()).format(date),
                style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
            Text(todays.size.toString() + " scheduled classes", style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (error.isNotBlank()) item { Text(error, color = MaterialTheme.colorScheme.error) }
        if (batchId.isBlank()) item { Text("No batch assigned yet.") }
        else if (todays.isEmpty()) item {
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.fillMaxWidth().padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Icon(Icons.Default.EventAvailable, null, Modifier.size(38.dp), tint = MaterialTheme.colorScheme.primary)
                    Text("Nothing scheduled", fontWeight = FontWeight.Bold)
                    Text("Classes scheduled for this date will appear here.", style = MaterialTheme.typography.bodySmall)
                }
            }
        } else items(todays, key = { it.id }) { m ->
            val expired = m.isExpired() || m.status == "ended" || m.status == "expired"
            Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer)) {
                Row(Modifier.padding(14.dp), verticalAlignment = Alignment.Top) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Icon(Icons.Default.Schedule, null, tint = MaterialTheme.colorScheme.primary)
                        Text(m.scheduledAt?.let { SimpleDateFormat("hh:mm a", Locale.getDefault()).format(it) } ?: "--:--",
                            style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
                    }
                    Spacer(Modifier.width(14.dp))
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                        Text(m.title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                        if (m.description.isNotBlank()) Text(m.description, style = MaterialTheme.typography.bodySmall)
                        Text(if (expired) "Session ended" else if (m.teacherJoined) "Live now" else "Scheduled • Waiting for teacher",
                            style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                        Button(onClick = { onJoin(m, staff) }, enabled = !expired && (staff || m.teacherJoined),
                            modifier = Modifier.fillMaxWidth()) {
                            Icon(Icons.Default.VideoCall, null); Spacer(Modifier.width(6.dp))
                            Text(if (staff && !m.teacherJoined) "Start class" else "Join class")
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun MeetingScreen(profile: Profile, onJoin: (MeetingItem, Boolean) -> Unit) {
    val staff = profile.role == "admin" || profile.role == "teacher"
    var batches by remember { mutableStateOf<List<BatchItem>>(emptyList()) }
    var selectedBatchId by remember { mutableStateOf("") }
    var meetings by remember { mutableStateOf<List<MeetingItem>>(emptyList()) }
    var error by remember { mutableStateOf("") }
    var showCreate by remember { mutableStateOf(false) }
    var deletingMeeting by remember { mutableStateOf<MeetingItem?>(null) }

    DisposableEffect(profile.uid, profile.role) {
        val listener = Repository.observeBatches(profile, { loaded ->
            batches = loaded
            if (selectedBatchId.isBlank() || loaded.none { it.id == selectedBatchId }) {
                selectedBatchId = loaded.firstOrNull()?.id ?: ""
            }
        }, { error = it })
        onDispose { listener.remove() }
    }
    DisposableEffect(profile.uid, profile.role, selectedBatchId) {
        if (selectedBatchId.isBlank()) {
            meetings = emptyList()
            onDispose { }
        } else {
            val listener = Repository.observeMeetings(profile, selectedBatchId,
                { meetings = it }, { error = it })
            onDispose { listener.remove() }
        }
    }

    Column(Modifier.fillMaxSize().padding(14.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Live Meetings", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                Text("Jitsi video classes • 80-minute sessions", style = MaterialTheme.typography.bodySmall)
            }
            if (staff) Button(onClick = { showCreate = true }, enabled = batches.isNotEmpty()) {
                Icon(Icons.Default.Add, contentDescription = null)
                Spacer(Modifier.width(5.dp))
                Text("New Meeting")
            }
        }
        if (batches.isNotEmpty() && profile.role != "customer_service") {
            var batchMenu by remember { mutableStateOf(false) }
            Box(Modifier.fillMaxWidth().padding(vertical = 10.dp)) {
                OutlinedButton(onClick = { batchMenu = true }, modifier = Modifier.fillMaxWidth()) {
                    Text(batches.firstOrNull { it.id == selectedBatchId }?.name ?: "Select batch")
                }
                DropdownMenu(expanded = batchMenu, onDismissRequest = { batchMenu = false }) {
                    batches.forEach { batch ->
                        DropdownMenuItem(text = { Text(batch.name) }, onClick = {
                            selectedBatchId = batch.id
                            batchMenu = false
                        })
                    }
                }
            }
        }
        if (error.isNotBlank()) Text(error, color = MaterialTheme.colorScheme.error)
        if (selectedBatchId.isBlank()) {
            Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                Text("No assigned batch is available.")
            }
        } else if (meetings.isEmpty()) {
            Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                Text(if (staff) "No meetings yet. Create a new meeting." else "No live meeting is available yet.")
            }
        } else {
            LazyColumn(Modifier.weight(1f).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                items(meetings) { meeting ->
                    val expired = meeting.isExpired() || meeting.status == "expired" || meeting.status == "ended"
                    Card(Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(7.dp)) {
                            Text(meeting.title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                            if (meeting.description.isNotBlank()) Text(meeting.description)
                            meeting.scheduledAt?.let { scheduled ->
                                Text("Scheduled: " + SimpleDateFormat("EEE, d MMM • hh:mm a", Locale.getDefault()).format(scheduled),
                                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.primary)
                            }
                            Text(
                                when {
                                    expired -> "Expired"
                                    meeting.teacherJoined -> "Teacher has joined • Meeting is open"
                                    else -> "Scheduled • Waiting for teacher to start"
                                },
                                color = if (expired) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
                                style = MaterialTheme.typography.labelMedium
                            )
                            if (meeting.expiresAt != null && !expired) {
                                Text("Ends: " + SimpleDateFormat("hh:mm a", Locale.getDefault()).format(meeting.expiresAt),
                                    style = MaterialTheme.typography.bodySmall)
                            }
                            val canJoin = !expired && (staff || meeting.teacherJoined)
                            Button(
                                onClick = { onJoin(meeting, staff) },
                                enabled = canJoin,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text(
                                    when {
                                        expired -> "Meeting expired"
                                        staff && !meeting.teacherJoined -> "Start as Teacher / Moderator"
                                        staff -> "Join Meeting"
                                        else -> "Join as Viewer"
                                    }
                                )
                            }
                            if (!staff && !meeting.teacherJoined) {
                                Text("Students can join after the teacher starts the meeting.",
                                    style = MaterialTheme.typography.bodySmall)
                            }
                            if (profile.role == "admin") TextButton(onClick = { deletingMeeting = meeting }) { Text("Delete meeting") }
                        }
                    }
                }
            }
        }
    }
    val meetingToDelete = deletingMeeting
    if (meetingToDelete != null) AlertDialog(
        onDismissRequest = { deletingMeeting = null },
        title = { Text("Delete meeting?") },
        text = { Text("Delete ${meetingToDelete.title}? Students will no longer see this meeting in the app.") },
        confirmButton = { TextButton(onClick = {
            Repository.deleteContent("meetings", meetingToDelete.id) { result ->
                if (result == null) deletingMeeting = null else error = result
            }
        }) { Text("Delete") } },
        dismissButton = { TextButton(onClick = { deletingMeeting = null }) { Text("Cancel") } }
    )
    if (showCreate) {
        CreateMeetingDialog(profile, batches, onDismiss = { showCreate = false }) {
            showCreate = false
        }
    }
}


@Composable
private fun CreateMeetingDialog(
    profile: Profile, batches: List<BatchItem>, onDismiss: () -> Unit, onCreated: (MeetingItem) -> Unit
) {
    var title by remember { mutableStateOf("Live Class") }
    var description by remember { mutableStateOf("") }
    var batchId by remember { mutableStateOf(batches.firstOrNull()?.id ?: "") }
    var batchMenu by remember { mutableStateOf(false) }
    var dateText by remember { mutableStateOf(SimpleDateFormat("yyyy-MM-dd", Locale.getDefault()).format(Date())) }
    var timeText by remember { mutableStateOf("18:00") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = { if (!busy) onDismiss() },
        title = { Text("Schedule a Jitsi class") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Box {
                    OutlinedButton(onClick = { batchMenu = true }, modifier = Modifier.fillMaxWidth()) {
                        Text(batches.firstOrNull { it.id == batchId }?.name ?: "Select batch")
                    }
                    DropdownMenu(batchMenu, { batchMenu = false }) {
                        batches.forEach { b -> DropdownMenuItem(text = { Text(b.name) }, onClick = { batchId = b.id; batchMenu = false }) }
                    }
                }
                OutlinedTextField(title, { title = it }, label = { Text("Class / subject") }, singleLine = true)
                OutlinedTextField(description, { description = it }, label = { Text("Description (optional)") }, minLines = 2)
                OutlinedTextField(dateText, { dateText = it }, label = { Text("Date (YYYY-MM-DD)") }, singleLine = true)
                OutlinedTextField(timeText, { timeText = it }, label = { Text("Start time (24-hour HH:mm)") }, singleLine = true)
                Text("Students in this batch will see the class on their Timetable and can join after the teacher starts it.",
                    style = MaterialTheme.typography.bodySmall)
                if (error.isNotBlank()) Text(error, color = MaterialTheme.colorScheme.error)
            }
        },
        confirmButton = {
            TextButton(enabled = !busy && title.isNotBlank() && batchId.isNotBlank(), onClick = {
                val scheduled = runCatching {
                    SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault()).apply { isLenient = false }.parse(dateText + " " + timeText)
                }.getOrNull()
                if (scheduled == null) error = "Enter a valid date and time."
                else if (scheduled.before(Date())) error = "Choose a future date and time."
                else {
                    busy = true
                    Repository.createMeeting(profile, batchId, title, description, scheduled) { meeting, result ->
                        busy = false
                        if (meeting != null) onCreated(meeting) else error = result ?: "Could not schedule class."
                    }
                }
            }) { Text(if (busy) "Scheduling…" else "Schedule class") }
        },
        dismissButton = { TextButton(enabled = !busy, onClick = onDismiss) { Text("Cancel") } }
    )
}

@Composable
private fun SubmissionDialog(profile: Profile, assignment: FeedItem, dismiss: () -> Unit, onResult: (String?) -> Unit) {
    var answer by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = { if (!busy) dismiss() },
        title = { Text("Submit: ${assignment.title}") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(answer, { answer = it }, label = { Text("Your answer / submission link") },
                    modifier = Modifier.fillMaxWidth(), minLines = 3)
                if (error.isNotBlank()) Text(error, color = MaterialTheme.colorScheme.error)
            }
        },
        confirmButton = {
            TextButton(enabled = !busy && answer.isNotBlank(), onClick = {
                busy = true
                Repository.submitAssignment(profile, assignment, answer) { result ->
                    busy = false
                    if (result == null) { onResult(null); dismiss() } else error = result
                }
            }) { Text(if (busy) "Submitting…" else "Submit") }
        },
        dismissButton = { TextButton(enabled = !busy, onClick = dismiss) { Text("Cancel") } }
    )
}

@Composable
private fun SubmissionsScreen(profile: Profile) {
    var entries by remember { mutableStateOf<List<SubmissionItem>>(emptyList()) }
    var batches by remember { mutableStateOf<List<BatchItem>>(emptyList()) }
    var assignments by remember { mutableStateOf<List<FeedItem>>(emptyList()) }
    var selectedBatchId by remember { mutableStateOf("") }
    var selectedAssignmentId by remember { mutableStateOf("") }
    var batchMenu by remember { mutableStateOf(false) }
    var assignmentMenu by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf("") }
    var reviewing by remember { mutableStateOf<SubmissionItem?>(null) }
    DisposableEffect(profile.uid, profile.role, profile.batchIds) {
        val batchListener = Repository.observeBatches(profile, { loaded ->
            batches = loaded
            if (selectedBatchId.isNotBlank() && loaded.none { it.id == selectedBatchId }) selectedBatchId = ""
        }, { error = it })
        val submissionListener = Repository.observeSubmissions(profile, { entries = it }, { error = it })
        val assignmentListeners = mutableListOf<ListenerRegistration>()
        val assignmentMap = mutableMapOf<String, FeedItem>()
        fun refreshAssignments() { assignments = assignmentMap.values.sortedBy { it.title.lowercase() } }
        if (profile.role == "admin") {
            assignmentListeners.add(Repository.observeFeed("assignments", profile, "", { loaded ->
                assignmentMap.clear(); loaded.forEach { assignmentMap[it.id] = it }; refreshAssignments()
            }, { error = it }))
        } else {
            profile.batchIds.distinct().take(30).forEach { batchId ->
                assignmentListeners.add(Repository.observeFeed("assignments", profile, batchId, { loaded ->
                    synchronized(assignmentMap) {
                        assignmentMap.entries.removeAll { it.value.batchId == batchId }
                        loaded.forEach { assignmentMap[it.id] = it }
                        refreshAssignments()
                    }
                }, { error = it }))
            }
        }
        onDispose {
            batchListener.remove()
            submissionListener?.remove()
            assignmentListeners.forEach { it.remove() }
        }
    }
    val batchEntries = if (selectedBatchId.isBlank()) entries else entries.filter { it.batchId == selectedBatchId }
    val availableAssignments = assignments.filter { selectedBatchId.isBlank() || it.batchId == selectedBatchId }
    val visibleEntries = batchEntries.filter { selectedAssignmentId.isBlank() || it.assignmentId == selectedAssignmentId }
    Column(Modifier.fillMaxSize().padding(14.dp)) {
        Text("Homework submissions", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
        if (profile.role == "teacher" || profile.role == "admin") {
            Box(Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
                OutlinedButton(onClick = { batchMenu = true }, modifier = Modifier.fillMaxWidth()) {
                    Text(if (selectedBatchId.isBlank()) "All batches" else batches.firstOrNull { it.id == selectedBatchId }?.name ?: "Selected batch")
                    Icon(Icons.Default.ArrowDropDown, contentDescription = null)
                }
                DropdownMenu(expanded = batchMenu, onDismissRequest = { batchMenu = false }) {
                    DropdownMenuItem(text = { Text("All batches") }, onClick = { selectedBatchId = ""; selectedAssignmentId = ""; batchMenu = false })
                    batches.forEach { batch ->
                        DropdownMenuItem(text = { Text(batch.name) }, onClick = {
                            selectedBatchId = batch.id; selectedAssignmentId = ""; batchMenu = false
                        })
                    }
                }
            }
            Box(Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
                OutlinedButton(onClick = { assignmentMenu = true }, modifier = Modifier.fillMaxWidth()) {
                    Text(if (selectedAssignmentId.isBlank()) "Choose assignment" else availableAssignments.firstOrNull { it.id == selectedAssignmentId }?.title ?: "Selected assignment")
                    Icon(Icons.Default.ArrowDropDown, contentDescription = null)
                }
                DropdownMenu(expanded = assignmentMenu, onDismissRequest = { assignmentMenu = false }) {
                    DropdownMenuItem(text = { Text("All assignments") }, onClick = { selectedAssignmentId = ""; assignmentMenu = false })
                    availableAssignments.forEach { assignment ->
                        DropdownMenuItem(text = { Text(assignment.title) }, onClick = {
                            selectedAssignmentId = assignment.id; assignmentMenu = false
                        })
                    }
                }
            }
        }
        Text("${visibleEntries.size} submission(s)", style = MaterialTheme.typography.bodySmall)
        if (error.isNotBlank()) Text(error, color = MaterialTheme.colorScheme.error)
        if (visibleEntries.isEmpty()) Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
            Text(if (selectedAssignmentId.isNotBlank()) "No submissions for this assignment yet." else "No submissions yet.")
        } else LazyColumn(Modifier.weight(1f).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(visibleEntries, key = { it.id }) { item ->
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(14.dp)) {
                        Text(item.title, fontWeight = FontWeight.Bold)
                        Text("Student: " + item.studentName.ifBlank { "Name not available" })
                        Text("Student ID: " + item.studentId)
                        Text("Batch: " + (batches.firstOrNull { it.id == item.batchId }?.name ?: item.batchId))
                        Text("Status: ${item.status}")
                        Text(item.answer)
                        if (item.feedback.isNotBlank()) Text("Feedback: " + item.feedback)
                        if (profile.role == "admin" || profile.role == "teacher") {
                            TextButton(onClick = { reviewing = item }) { Text("Review submission") }
                        }
                    }
                }
            }
        }
    }
    val item = reviewing
    if (item != null) {
        var feedback by remember(item.id) { mutableStateOf(item.feedback) }
        var busy by remember { mutableStateOf(false) }
        AlertDialog(
            onDismissRequest = { if (!busy) reviewing = null },
            title = { Text("Review submission") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(item.studentName.ifBlank { item.studentId })
                    Text(item.answer)
                    OutlinedTextField(feedback, { feedback = it }, label = { Text("Feedback") })
                }
            },
            confirmButton = {
                TextButton(enabled = !busy, onClick = {
                    busy = true
                    Repository.markSubmissionReviewed(item.id, profile.uid, feedback) { result ->
                        busy = false
                        if (result == null) reviewing = null else error = result
                    }
                }) { Text("Mark reviewed") }
            },
            dismissButton = { TextButton(onClick = { reviewing = null }) { Text("Cancel") } }
        )
    }
}

@Composable
private fun PublishDialog(page: String, profile: Profile, dismiss: () -> Unit) {
    var title by remember { mutableStateOf("") }
    var subject by remember { mutableStateOf("") }
    var description by remember { mutableStateOf("") }
    var url by remember { mutableStateOf("") }
    var dueDate by remember { mutableStateOf("") }
    var error by remember { mutableStateOf("") }
    var batches by remember { mutableStateOf<List<BatchItem>>(emptyList()) }
    var selectedBatchId by remember { mutableStateOf("") }
    var batchMenu by remember { mutableStateOf(false) }
    DisposableEffect(profile.uid) {
        val listener = Repository.observeBatches(profile, { loaded ->
            batches = loaded
            if (selectedBatchId.isBlank()) selectedBatchId = loaded.firstOrNull()?.id ?: ""
        }, { error = it })
        onDispose { listener.remove() }
    }
    val collection = when (page) { "classes" -> "classes"; "materials" -> "materials"; "assignments" -> "assignments"; "tests" -> "tests"; "meetings" -> "meetings"; else -> "notices" }
    AlertDialog(onDismissRequest = dismiss, title = { Text("Publish " + collection) }, text = {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("Batch", style = MaterialTheme.typography.labelLarge)
            Box {
                OutlinedButton(onClick = { batchMenu = true }, modifier = Modifier.fillMaxWidth()) {
                    Text(batches.firstOrNull { it.id == selectedBatchId }?.name ?: "Select a batch")
                }
                DropdownMenu(expanded = batchMenu, onDismissRequest = { batchMenu = false }) {
                    batches.forEach { batch ->
                        DropdownMenuItem(text = { Text(batch.name) }, onClick = {
                            selectedBatchId = batch.id
                            batchMenu = false
                        })
                    }
                }
            }
            OutlinedTextField(title, { title = it }, label = { Text("Title") })
            if (collection != "notices") OutlinedTextField(subject, { subject = it }, label = { Text("Subject") })
            OutlinedTextField(description, { description = it }, label = { Text("Description") })
            if (collection == "assignments") OutlinedTextField(dueDate, { dueDate = it }, label = { Text("Due date") })
            OutlinedTextField(url, { url = it }, label = { Text("External resource URL") })
            if (error.isNotBlank()) Text(error, color = MaterialTheme.colorScheme.error)
        }
    }, confirmButton = { TextButton(onClick = {
        if (selectedBatchId.isBlank()) error = "Create or assign a batch before publishing."
        else if (title.isBlank()) error = "Title is required"
        else Repository.publish(collection, profile.uid, selectedBatchId, title, subject, description, url, dueDate) { result ->
            if (result == null) dismiss() else error = result
        }
    }) { Text("Publish") } }, dismissButton = { TextButton(onClick = dismiss) { Text("Cancel") } })
}

@Composable
private fun CommunityScreen(profile: Profile) {
    var batches by remember { mutableStateOf<List<BatchItem>>(emptyList()) }
    var selectedBatchId by remember { mutableStateOf("") }
    var messages by remember { mutableStateOf<List<ChatItem>>(emptyList()) }
    var draft by remember { mutableStateOf("") }
    var error by remember { mutableStateOf("") }
    var batchMenu by remember { mutableStateOf(false) }
    var pendingDelete by remember { mutableStateOf<Pair<ChatItem, Boolean>?>(null) }
    var sending by remember { mutableStateOf(false) }

    DisposableEffect(profile.uid, profile.role) {
        val listener = Repository.observeCommunityBatches(profile, { loaded ->
            batches = loaded
            if (selectedBatchId.isBlank() || loaded.none { it.id == selectedBatchId }) {
                selectedBatchId = loaded.firstOrNull()?.id ?: ""
            }
        }, { error = it })
        onDispose { listener.remove() }
    }
    DisposableEffect(selectedBatchId) {
        if (selectedBatchId.isBlank()) {
            messages = emptyList()
            onDispose { }
        } else {
            val listener = Repository.observeChat(selectedBatchId, profile.uid, { messages = it }, { error = it })
            onDispose { listener.remove() }
        }
    }

    Column(Modifier.fillMaxSize().padding(horizontal = 12.dp, vertical = 10.dp)) {
        Card(
            Modifier.fillMaxWidth(),
            shape = MaterialTheme.shapes.extraLarge,
            colors = CardDefaults.cardColors(containerColor = Color(0xFF29236F)),
            elevation = CardDefaults.cardElevation(defaultElevation = 4.dp)
        ) {
            Row(Modifier.fillMaxWidth().padding(17.dp), verticalAlignment = Alignment.CenterVertically) {
                Surface(shape = MaterialTheme.shapes.large, color = Color(0xFF5146D8)) {
                    Icon(Icons.Default.Forum, contentDescription = null, tint = Color.White,
                        modifier = Modifier.padding(12.dp).size(28.dp))
                }
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Text("Community Chat", style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.ExtraBold, color = Color.White)
                    Text("Learn together • Share ideas • Stay connected",
                        style = MaterialTheme.typography.bodySmall, color = Color(0xFFDAD7FF))
                }
                Surface(shape = MaterialTheme.shapes.large, color = Color(0xFF423B91)) {
                    Text("${messages.size}", modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp),
                        color = Color.White, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.labelLarge)
                }
            }
        }

        Spacer(Modifier.height(10.dp))
        Card(Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.large,
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)) {
            Row(Modifier.fillMaxWidth().clickable { batchMenu = true }.padding(horizontal = 14.dp, vertical = 11.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Default.Groups, null, tint = MaterialTheme.colorScheme.primary)
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Text("CURRENT BATCH", style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant, fontWeight = FontWeight.Bold)
                    Text(batches.firstOrNull { it.id == selectedBatchId }?.name ?: "Select batch",
                        style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface)
                }
                Icon(Icons.Default.ExpandMore, contentDescription = "Choose batch")
                DropdownMenu(expanded = batchMenu, onDismissRequest = { batchMenu = false }) {
                    batches.forEach { batch ->
                        DropdownMenuItem(text = { Text(batch.name) },
                            leadingIcon = { Icon(Icons.Default.Groups, null) },
                            onClick = {
                                selectedBatchId = batch.id
                                messages = emptyList()
                                error = ""
                                batchMenu = false
                            })
                    }
                }
            }
        }

        val deleteTarget = pendingDelete
        if (deleteTarget != null) {
            AlertDialog(
                onDismissRequest = { pendingDelete = null },
                title = { Text(if (deleteTarget.second) "Delete for everyone?" else "Delete for me?") },
                text = { Text(if (deleteTarget.second) "This message will no longer be visible to anyone in this batch." else "This message will be hidden only from your chat.") },
                confirmButton = {
                    TextButton(onClick = {
                        val (item, everyone) = deleteTarget
                        if (everyone) Repository.deleteChatForEveryone(item.id) { result ->
                            if (result != null) error = result
                            pendingDelete = null
                        } else Repository.deleteChatForMe(profile.uid, item.id) { result ->
                            if (result != null) error = result
                            pendingDelete = null
                        }
                    }) { Text("Delete") }
                },
                dismissButton = { TextButton(onClick = { pendingDelete = null }) { Text("Cancel") } }
            )
        }

        if (selectedBatchId.isBlank()) {
            Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(9.dp)) {
                    Icon(Icons.Default.MarkChatUnread, null, modifier = Modifier.size(54.dp),
                        tint = MaterialTheme.colorScheme.primary)
                    Text("Your class community starts here", fontWeight = FontWeight.Bold,
                        style = MaterialTheme.typography.titleMedium)
                    Text("No assigned batch is available for chat.",
                        color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
                }
            }
        } else {
            if (messages.isEmpty()) {
                Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Surface(shape = MaterialTheme.shapes.extraLarge, color = MaterialTheme.colorScheme.primaryContainer) {
                            Icon(Icons.Default.WavingHand, null, modifier = Modifier.padding(18.dp).size(36.dp),
                                tint = MaterialTheme.colorScheme.primary)
                        }
                        Text("Say hello to your batch!", fontWeight = FontWeight.Bold,
                            style = MaterialTheme.typography.titleMedium)
                        Text("Start a helpful conversation with your classmates.",
                            color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
                    }
                }
            } else {
                LazyColumn(Modifier.weight(1f).fillMaxWidth(),
                    contentPadding = PaddingValues(vertical = 10.dp, horizontal = 2.dp),
                    verticalArrangement = Arrangement.spacedBy(9.dp)) {
                    items(messages, key = { it.id }) { message ->
                        val mine = message.uid == profile.uid
                        var menuOpen by remember(message.id) { mutableStateOf(false) }
                        Row(Modifier.fillMaxWidth(),
                            horizontalArrangement = if (mine) Arrangement.End else Arrangement.Start,
                            verticalAlignment = Alignment.Bottom) {
                            if (!mine) {
                                Surface(Modifier.size(34.dp), shape = MaterialTheme.shapes.large,
                                    color = Color(0xFFE4E1FF)) {
                                    Box(contentAlignment = Alignment.Center) {
                                        Text(message.name.trim().firstOrNull()?.uppercase() ?: "?",
                                            color = Color(0xFF5146D8), fontWeight = FontWeight.ExtraBold)
                                    }
                                }
                                Spacer(Modifier.width(7.dp))
                            }
                            Card(Modifier.widthIn(max = 310.dp), shape = MaterialTheme.shapes.large,
                                colors = CardDefaults.cardColors(containerColor = if (mine) MaterialTheme.colorScheme.primaryContainer
                                    else MaterialTheme.colorScheme.surfaceVariant),
                                elevation = CardDefaults.cardElevation(defaultElevation = 1.dp)) {
                                Column(Modifier.padding(horizontal = 12.dp, vertical = 9.dp),
                                    verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Text(if (mine) "You" else message.name, Modifier.weight(1f),
                                            color = if (mine) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.primary,
                                            style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
                                        Box {
                                            IconButton(onClick = { menuOpen = true }, modifier = Modifier.size(28.dp)) {
                                                Icon(Icons.Default.MoreHoriz, contentDescription = "Message options",
                                                    modifier = Modifier.size(18.dp), tint = MaterialTheme.colorScheme.onSurface)
                                            }
                                            DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                                                DropdownMenuItem(text = { Text("Delete for me") }, onClick = {
                                                    menuOpen = false
                                                    pendingDelete = message to false
                                                })
                                                if (!message.deleted && (mine || profile.role == "admin" || profile.role == "teacher")) {
                                                    DropdownMenuItem(text = { Text("Delete for everyone") }, onClick = {
                                                        menuOpen = false
                                                        pendingDelete = message to true
                                                    })
                                                }
                                            }
                                        }
                                    }
                                    Text(message.message,
                                        color = if (message.deleted) MaterialTheme.colorScheme.onSurfaceVariant
                                            else if (mine) MaterialTheme.colorScheme.onPrimaryContainer
                                            else MaterialTheme.colorScheme.onSurfaceVariant,
                                        style = MaterialTheme.typography.bodyMedium)
                                    Text(message.time, Modifier.align(Alignment.End),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            }
                        }
                    }
                }
            }

            if (error.isNotBlank()) Text(error, color = MaterialTheme.colorScheme.error,
                style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(horizontal = 5.dp, vertical = 3.dp))
            Card(Modifier.fillMaxWidth().padding(top = 5.dp, bottom = 3.dp),
                shape = MaterialTheme.shapes.extraLarge,
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)) {
                Row(Modifier.fillMaxWidth().padding(horizontal = 7.dp, vertical = 5.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(value = draft, onValueChange = { draft = it },
                        modifier = Modifier.weight(1f), placeholder = { Text("Write a message…") },
                        maxLines = 4, shape = MaterialTheme.shapes.extraLarge)
                    Spacer(Modifier.width(6.dp))
                    FilledIconButton(enabled = draft.isNotBlank() && !sending, onClick = {
                        val value = draft.trim()
                        if (value.isNotBlank()) {
                            sending = true
                            Repository.sendMessage(profile, selectedBatchId, value) { result ->
                                sending = false
                                if (result == null) draft = "" else error = result
                            }
                        }
                    }, modifier = Modifier.size(50.dp)) {
                        if (sending) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp,
                            color = MaterialTheme.colorScheme.onPrimary)
                        else Icon(Icons.Default.Send, contentDescription = "Send message")
                    }
                }
            }
            Text("Keep it kind and respectful ✨", Modifier.fillMaxWidth().padding(bottom = 2.dp),
                textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}


@Composable
private fun ServiceRequestsScreen(profile: Profile) {
    val staff = profile.role == "customer_service" || profile.role == "admin"
    var subject by remember { mutableStateOf("") }
    var message by remember { mutableStateOf("") }
    var category by remember { mutableStateOf("General help") }
    var items by remember { mutableStateOf<List<com.google.firebase.firestore.DocumentSnapshot>>(emptyList()) }
    var error by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var selectedId by remember { mutableStateOf("") }
    var reply by remember { mutableStateOf("") }
    DisposableEffect(profile.uid, profile.role) {
        val q = if (staff) Repository.db.collection("supportRequests")
            else Repository.db.collection("supportRequests").whereEqualTo("requesterUid", profile.uid)
        val listener = q.addSnapshotListener { snap, e ->
            if (e != null) error = e.localizedMessage ?: "Unable to load requests"
            else items = snap?.documents?.sortedByDescending {
                it.getTimestamp("createdAt")?.toDate()?.time ?: 0L
            } ?: emptyList()
        }
        onDispose { listener.remove() }
    }
    LazyColumn(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item { Text(if (staff) "Customer Service Inbox" else "My Service Requests",
            style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold) }
        if (!staff) item {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(category, { category = it }, label = { Text("Category") }, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(subject, { subject = it }, label = { Text("Subject") }, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(message, { message = it }, label = { Text("Describe your issue") }, modifier = Modifier.fillMaxWidth(), minLines = 3)
                Button(enabled = !busy && subject.isNotBlank() && message.isNotBlank(), onClick = {
                    busy = true
                    Repository.db.collection("supportRequests").add(mapOf(
                        "requesterUid" to profile.uid, "requesterName" to profile.name,
                        "requesterEmail" to profile.email, "requesterRole" to profile.role,
                        "category" to category, "subject" to subject.trim(), "message" to message.trim(),
                        "status" to "open", "createdAt" to FieldValue.serverTimestamp(),
                        "updatedAt" to FieldValue.serverTimestamp()
                    )).addOnSuccessListener { busy = false; subject = ""; message = ""; error = "Request submitted." }
                        .addOnFailureListener { busy = false; error = it.localizedMessage ?: "Request failed." }
                }, modifier = Modifier.fillMaxWidth()) { Text("Submit request") }
            }
        }
        if (error.isNotBlank()) item { Text(error, color = MaterialTheme.colorScheme.error) }
        if (items.isEmpty()) item { Text("No requests yet.") }
        items(items, key = { it.id }) { doc ->
            Card(Modifier.fillMaxWidth().clickable { selectedId = doc.id; reply = doc.getString("response") ?: "" }) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(doc.getString("subject") ?: "Support request", fontWeight = FontWeight.Bold)
                    Text((doc.getString("status") ?: "open").uppercase(), color = MaterialTheme.colorScheme.primary)
                    if (staff) Text((doc.getString("requesterName") ?: "") + " • " + (doc.getString("requesterEmail") ?: ""),
                        style = MaterialTheme.typography.bodySmall)
                    Text(doc.getString("message") ?: "")
                    val answer = doc.getString("response") ?: ""
                    if (answer.isNotBlank()) Text("Reply: " + answer)
                }
            }
        }
    }
    val current = items.firstOrNull { it.id == selectedId }
    if (current != null) AlertDialog(
        onDismissRequest = { selectedId = "" },
        title = { Text(current.getString("subject") ?: "Request") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(current.getString("message") ?: "")
                if (staff && (current.getString("category") ?: "").contains("password", ignoreCase = true)) {
                    Text("Password reset is sent securely by Firebase. Staff cannot view or set the user's password.",
                        style = MaterialTheme.typography.bodySmall)
                    OutlinedButton(enabled = !busy && !current.getString("requesterEmail").isNullOrBlank(),
                        onClick = {
                            busy = true
                            Repository.auth.sendPasswordResetEmail(current.getString("requesterEmail")!!.trim())
                                .addOnSuccessListener { busy = false; error = "Password reset email sent to requester." }
                                .addOnFailureListener { busy = false; error = it.localizedMessage ?: "Could not send reset email." }
                        }, modifier = Modifier.fillMaxWidth()) { Text("Send password reset email") }
                }
                if (staff) OutlinedTextField(reply, { reply = it }, label = { Text("Reply / resolution") }, minLines = 3)
                else Text("Status: " + (current.getString("status") ?: "open"))
            }
        },
        confirmButton = {
            if (staff) TextButton(enabled = !busy, onClick = {
                busy = true
                Repository.db.collection("supportRequests").document(selectedId).update(mapOf(
                    "response" to reply.trim(), "status" to if (reply.isBlank()) "in_progress" else "resolved",
                    "handledBy" to profile.uid, "updatedAt" to FieldValue.serverTimestamp()
                )).addOnSuccessListener { busy = false; selectedId = "" }
                    .addOnFailureListener { busy = false; error = it.localizedMessage ?: "Update failed." }
            }) { Text("Save / resolve") }
            else TextButton(onClick = { selectedId = "" }) { Text("Close") }
        },
        dismissButton = { TextButton(onClick = { selectedId = "" }) { Text("Done") } }
    )
}

@Composable
private fun UserManagement() {
    val context = LocalContext.current
    var users by remember { mutableStateOf<List<Profile>>(emptyList()) }
    var error by remember { mutableStateOf("") }
    var showAddUser by remember { mutableStateOf(false) }
    var searchQuery by remember { mutableStateOf("") }
    var roleFilter by remember { mutableStateOf("student") }
    var roleMenu by remember { mutableStateOf(false) }
    var batches by remember { mutableStateOf<List<BatchItem>>(emptyList()) }
    var assigningUser by remember { mutableStateOf<Profile?>(null) }
    var deletingUser by remember { mutableStateOf<Profile?>(null) }
    var deletingUserBusy by remember { mutableStateOf(false) }
    DisposableEffect(Unit) {
        val batchListener = Repository.db.collection("batches").addSnapshotListener { snapshot, e ->
            if (e == null) batches = snapshot?.documents?.map { d -> BatchItem(d.id, d.getString("name") ?: "Unnamed batch", d.getString("course") ?: "") } ?: emptyList()
        }
        val listener = Repository.db.collection("users").addSnapshotListener { snapshot, e ->
            if (e != null) error = e.localizedMessage ?: "Unable to load users"
            else users = snapshot?.documents?.map { d ->
                val status = if (d.getBoolean("disabled") == true || d.getString("status") == "deactivated") "deactivated"
                    else if (d.getBoolean("approved") == true || d.getString("status") == "approved") "approved"
                    else (d.getString("status") ?: "pending")
                Profile(d.id, d.getString("name") ?: "", d.getString("email") ?: "",
                    d.getString("role") ?: "student", status,
                    (d.get("batchIds") as? List<*>)?.filterIsInstance<String>() ?: emptyList())
            } ?: emptyList()
        }
        onDispose { listener.remove(); batchListener.remove() }
    }
    Column(Modifier.fillMaxSize().padding(14.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("User Management", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                Text("${users.count { it.status != "deactivated" }} active/listed accounts", style = MaterialTheme.typography.bodySmall)
            }
            Button(onClick = { showAddUser = true }) {
                Icon(Icons.Default.PersonAdd, contentDescription = null)
                Spacer(Modifier.width(6.dp))
                Text("Add User")
            }
        }
        Box(Modifier.fillMaxWidth()) {
            OutlinedButton(onClick = { roleMenu = true }, modifier = Modifier.fillMaxWidth()) {
                Text("Account type: " + mapOf("student" to "Students", "teacher" to "Teachers", "admin" to "Admins",
                    "customer_service" to "Customer Service", "all" to "All accounts")[roleFilter])
                Spacer(Modifier.weight(1f)); Icon(Icons.Default.ExpandMore, null)
            }
            DropdownMenu(roleMenu, { roleMenu = false }) {
                listOf("student" to "Students", "teacher" to "Teachers", "admin" to "Admins",
                    "customer_service" to "Customer Service", "all" to "All accounts").forEach { (value, label) ->
                    DropdownMenuItem(text = { Text(label) }, onClick = { roleFilter = value; roleMenu = false })
                }
            }
        }
        OutlinedTextField(
            value = searchQuery,
            onValueChange = { searchQuery = it },
            modifier = Modifier.fillMaxWidth().padding(top = 10.dp, bottom = 6.dp),
            singleLine = true,
            placeholder = { Text("Search users by name, email, or role") },
            leadingIcon = { Icon(Icons.Default.Search, contentDescription = "Search users") },
            trailingIcon = {
                if (searchQuery.isNotBlank()) {
                    IconButton(onClick = { searchQuery = "" }) {
                        Icon(Icons.Default.Close, contentDescription = "Clear search")
                    }
                }
            }
        )
        if (error.isNotBlank()) Text(error, color = MaterialTheme.colorScheme.error)
        val visibleUsers = users.filter { user ->
            user.status != "deactivated" && (roleFilter == "all" || user.role == roleFilter) && (
                searchQuery.isBlank() ||
                user.name.contains(searchQuery.trim(), ignoreCase = true) ||
                user.email.contains(searchQuery.trim(), ignoreCase = true) ||
                user.role.contains(searchQuery.trim(), ignoreCase = true)
            )
        }
        if (visibleUsers.isEmpty()) {
            Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                Text(if (searchQuery.isBlank()) "No active users found." else "No users match \"$searchQuery\".")
            }
        } else LazyColumn(Modifier.weight(1f)) {
            items(visibleUsers, key = { it.uid }) { user ->
                var expanded by remember { mutableStateOf(false) }
                Card(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                    Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(user.name, fontWeight = FontWeight.Bold)
                            Text(user.email, style = MaterialTheme.typography.bodySmall)
                            Text("Role: " + user.role + " • " + user.status.uppercase(),
                                style = MaterialTheme.typography.bodySmall)
                        }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            if (user.role == "student" || user.role == "teacher") TextButton(onClick = { assigningUser = user }) { Text("Assign") }
                            Box {
                            TextButton(onClick = { expanded = true }) { Text("Manage") }
                            DropdownMenu(expanded, { expanded = false }) {
                                if (user.status != "approved") {
                                    DropdownMenuItem(text = { Text("Approve account") }, onClick = {
                                        expanded = false
                                        Repository.db.collection("users").document(user.uid).update(mapOf("status" to "approved", "approved" to true))
                                            .addOnFailureListener { error = it.localizedMessage ?: "Update failed" }
                                    })
                                }
                                if (user.status != "rejected") {
                                    DropdownMenuItem(text = { Text("Reject account") }, onClick = {
                                        expanded = false
                                        Repository.db.collection("users").document(user.uid).update(mapOf("status" to "rejected", "approved" to false))
                                            .addOnFailureListener { error = it.localizedMessage ?: "Update failed" }
                                    })
                                }
                                listOf("student", "teacher", "admin", "customer_service").forEach { role ->
                                    DropdownMenuItem(text = { Text("Set role: " + role) }, onClick = {
                                        expanded = false
                                        Repository.db.collection("users").document(user.uid).update("role", role)
                                            .addOnFailureListener { error = it.localizedMessage ?: "Role update failed" }
                                    })
                                }
                                if (user.uid != Repository.auth.currentUser?.uid && user.status != "deactivated") {
                                    DropdownMenuItem(text = { Text("Deactivate user") }, onClick = {
                                        expanded = false
                                        deletingUser = user
                                    })
                                }
                            }
                            }
                        }
                    }
                }
            }
        }
    }
    val targetUser = assigningUser
    if (targetUser != null) {
        var selectedIds by remember(targetUser.uid) { mutableStateOf(targetUser.batchIds.toSet()) }
        var saving by remember { mutableStateOf(false) }
        AlertDialog(
            onDismissRequest = { if (!saving) assigningUser = null },
            title = { Text("Assign multiple batches to ${targetUser.name}") },
            text = {
                if (batches.isEmpty()) Text("Create a batch first.")
                else Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("Select all batches this account should access.")
                    batches.forEach { batch ->
                        Row(Modifier.fillMaxWidth().clickable {
                            selectedIds = if (selectedIds.contains(batch.id)) selectedIds - batch.id else selectedIds + batch.id
                        }.padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(checked = selectedIds.contains(batch.id), onCheckedChange = { checked ->
                                selectedIds = if (checked) selectedIds + batch.id else selectedIds - batch.id
                            })
                            Column {
                                Text(batch.name, fontWeight = FontWeight.Medium)
                                if (batch.course.isNotBlank()) Text(batch.course, style = MaterialTheme.typography.bodySmall)
                            }
                        }
                    }
                    if (error.isNotBlank()) Text(error, color = MaterialTheme.colorScheme.error)
                }
            },
            confirmButton = {
                TextButton(enabled = !saving, onClick = {
                    saving = true
                    Repository.setUserBatches(targetUser, selectedIds) { result ->
                        saving = false
                        if (result == null) assigningUser = null else error = result
                    }
                }) { Text(if (saving) "Saving…" else "Save assignments") }
            },
            dismissButton = { TextButton(enabled = !saving, onClick = { assigningUser = null }) { Text("Cancel") } }
        )
    }
    val userToDelete = deletingUser
    if (userToDelete != null) AlertDialog(
        onDismissRequest = { if (!deletingUserBusy) deletingUser = null },
        title = { Text("Deactivate user?") },
        text = { Text("${userToDelete.name} will disappear from this list and will no longer be able to use the app. Reactivation will only be possible from Firebase Console.") },
        confirmButton = { TextButton(enabled = !deletingUserBusy, onClick = {
            deletingUserBusy = true
            Repository.db.collection("users").document(userToDelete.uid)
                .update(mapOf("status" to "deactivated", "approved" to false, "disabled" to true))
                .addOnSuccessListener { deletingUserBusy = false; deletingUser = null }
                .addOnFailureListener { deletingUserBusy = false; error = it.localizedMessage ?: "Could not deactivate user." }
        }) { Text(if (deletingUserBusy) "Deactivating…" else "Deactivate") } },
        dismissButton = { TextButton(enabled = !deletingUserBusy, onClick = { deletingUser = null }) { Text("Cancel") } }
    )
    if (showAddUser) {
        AddUserDialog(
            context = context,
            onDismiss = { showAddUser = false },
            onCreated = { showAddUser = false; error = "" }
        )
    }
}

@Composable
private fun AddUserDialog(context: Context, onDismiss: () -> Unit, onCreated: () -> Unit) {
    var name by remember { mutableStateOf("") }
    var email by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var role by remember { mutableStateOf("student") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = { if (!busy) onDismiss() },
        title = { Text("Add new user") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(9.dp)) {
                OutlinedTextField(name, { name = it }, label = { Text("Full name") }, singleLine = true)
                OutlinedTextField(email, { email = it }, label = { Text("Email address") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email), singleLine = true)
                OutlinedTextField(password, { password = it }, label = { Text("Temporary password (min. 6 characters)") },
                    visualTransformation = PasswordVisualTransformation(), singleLine = true)
                Text("Account role", style = MaterialTheme.typography.labelLarge)
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilterChip(selected = role == "student", onClick = { role = "student" }, label = { Text("Student") })
                        FilterChip(selected = role == "teacher", onClick = { role = "teacher" }, label = { Text("Teacher") })
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilterChip(selected = role == "admin", onClick = { role = "admin" }, label = { Text("Admin") })
                        FilterChip(selected = role == "customer_service", onClick = { role = "customer_service" }, label = { Text("Customer Service") })
                    }
                }
                Text("The new account will be approved automatically.", style = MaterialTheme.typography.bodySmall)
                if (error.isNotBlank()) Text(error, color = MaterialTheme.colorScheme.error)
            }
        },
        confirmButton = {
            TextButton(enabled = !busy && name.isNotBlank() && email.isNotBlank() && password.length >= 6,
                onClick = {
                    busy = true
                    Repository.createUserAsAdmin(context, name, email, password, role) { result ->
                        busy = false
                        if (result == null) onCreated() else error = result
                    }
                }) {
                if (busy) CircularProgressIndicator(Modifier.size(18.dp)) else Text("Create account")
            }
        },
        dismissButton = { TextButton(enabled = !busy, onClick = onDismiss) { Text("Cancel") } }
    )
}