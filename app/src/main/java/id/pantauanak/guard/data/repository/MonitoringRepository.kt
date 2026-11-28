package id.pantauanak.guard.data.repository

import com.google.firebase.Timestamp
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.Query
import com.google.firebase.firestore.SetOptions
import id.pantauanak.guard.data.model.AppUsageRecord
import id.pantauanak.guard.data.model.ChildLocation
import id.pantauanak.guard.data.model.ChildProfile
import id.pantauanak.guard.data.model.WarningMessage
import id.pantauanak.guard.data.model.WarningStatus
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.tasks.await
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.random.Random

class MonitoringRepository(
    private val firestore: FirebaseFirestore = FirebaseFirestore.getInstance()
) {

    private val childrenCollection = firestore.collection("children")
    private val pairingCollection = firestore.collection("pairing_codes")
    private val warningsCollection = firestore.collection("warnings")

    private fun todayDateKey(): String =
        SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())

    /**
     * Membuat profil anak baru dan menghasilkan Kode Pairing 6 digit acak.
     */
    suspend fun createChildAndGeneratePairingCode(
        parentUid: String,
        childName: String,
        childAge: Int
    ): Result<ChildProfile> = runCatching {
        val code = generateSixDigitCode()
        val childDocRef = childrenCollection.document()
        val childId = childDocRef.id

        val childMap = mapOf(
            "childId" to childId,
            "parentUid" to parentUid,
            "childDeviceUid" to "",
            "name" to childName.trim(),
            "age" to childAge,
            "pairingCode" to code,
            "isPaired" to false,
            "isOnline" to false,
            "batteryLevel" to 100,
            "isCharging" to false,
            "currentAppName" to "Belum Terhubung",
            "currentAppPackage" to "",
            "totalScreenTimeMillis" to 0L,
            "lastHeartbeatMillis" to 0L,
            "fcmToken" to "",
            "location" to mapOf(
                "latitude" to -6.2088,
                "longitude" to 106.8456,
                "address" to "Menunggu aktivasi HP anak...",
                "accuracyMeters" to 0f,
                "updatedAtMillis" to 0L
            )
        )

        val pairingMap = mapOf(
            "code" to code,
            "childId" to childId,
            "childName" to childName.trim(),
            "parentUid" to parentUid,
            "isUsed" to false,
            "createdAt" to Timestamp.now(),
            "expiresAtMillis" to (System.currentTimeMillis() + 15 * 60 * 1000L)
        )

        firestore.runBatch { batch ->
            batch.set(childDocRef, childMap)
            batch.set(pairingCollection.document(code), pairingMap)
        }.await()

        ChildProfile(
            childId = childId,
            parentUid = parentUid,
            name = childName.trim(),
            age = childAge,
            pairingCode = code,
            isPaired = false
        )
    }

    /**
     * Memperbarui Kode Pairing 6 digit baru untuk anak yang sudah ada.
     */
    suspend fun regeneratePairingCode(
        parentUid: String,
        childId: String,
        childName: String
    ): Result<String> = runCatching {
        val code = generateSixDigitCode()
        val pairingMap = mapOf(
            "code" to code,
            "childId" to childId,
            "childName" to childName,
            "parentUid" to parentUid,
            "isUsed" to false,
            "createdAt" to Timestamp.now(),
            "expiresAtMillis" to (System.currentTimeMillis() + 15 * 60 * 1000L)
        )
        firestore.runBatch { batch ->
            batch.update(childrenCollection.document(childId), "pairingCode", code)
            batch.set(pairingCollection.document(code), pairingMap)
        }.await()
        code
    }

    /**
     * Memverifikasi & mengklaim Kode Pairing 6 digit dari HP Anak.
     */
    suspend fun claimPairingCode(
        code: String,
        childDeviceUid: String
    ): Result<ChildProfile> = runCatching {
        val cleanCode = code.trim()
        require(cleanCode.length == 6 && cleanCode.all { it.isDigit() }) {
            "Kode pairing harus terdiri dari 6 angka."
        }

        val doc = pairingCollection.document(cleanCode).get().await()
        if (!doc.exists()) {
            error("Kode pairing tidak ditemukan. Periksa kembali kode dari HP Orang Tua.")
        }

        val isUsed = doc.getBoolean("isUsed") ?: false
        if (isUsed) {
            error("Kode pairing ini sudah digunakan.")
        }

        val expiresAt = doc.getLong("expiresAtMillis") ?: 0L
        if (System.currentTimeMillis() > expiresAt) {
            error("Kode pairing sudah kedaluwarsa. Minta orang tua membuat kode baru.")
        }

        val childId = doc.getString("childId") ?: error("Data profil anak tidak valid.")
        val parentUid = doc.getString("parentUid") ?: ""
        val childName = doc.getString("childName") ?: "Anak"

        firestore.runBatch { batch ->
            batch.update(pairingCollection.document(cleanCode), "isUsed", true)
            batch.update(
                childrenCollection.document(childId),
                mapOf(
                    "isPaired" to true,
                    "isOnline" to true,
                    "childDeviceUid" to childDeviceUid,
                    "lastHeartbeatMillis" to System.currentTimeMillis()
                )
            )
        }.await()

        ChildProfile(
            childId = childId,
            parentUid = parentUid,
            childDeviceUid = childDeviceUid,
            name = childName,
            pairingCode = cleanCode,
            isPaired = true,
            isOnline = true
        )
    }

    /**
     * Mengamati daftar seluruh profil anak milik orang tua secara real-time.
     */
    fun observeChildrenForParent(parentUid: String): Flow<List<ChildProfile>> = callbackFlow {
        val registration = childrenCollection
            .whereEqualTo("parentUid", parentUid)
            .addSnapshotListener { snapshot, error ->
                if (error != null) {
                    close(error)
                    return@addSnapshotListener
                }
                val list = snapshot?.documents?.mapNotNull { doc ->
                    mapDocToChildProfile(doc.data, doc.id)
                }.orEmpty()
                trySend(list)
            }
        awaitClose { registration.remove() }
    }

    /**
     * Mengamati riwayat & durasi pemakaian aplikasi hari ini (diurutkan dari yang terlama).
     */
    fun observeTodayAppUsage(childId: String): Flow<List<AppUsageRecord>> = callbackFlow {
        val docRef = childrenCollection
            .document(childId)
            .collection("daily_usage")
            .document(todayDateKey())

        val registration = docRef.addSnapshotListener { snapshot, error ->
            if (error != null) {
                close(error)
                return@addSnapshotListener
            }
            @Suppress("UNCHECKED_CAST")
            val rawApps = snapshot?.get("apps") as? List<Map<String, Any?>> ?: emptyList()
            val records = rawApps.map { item ->
                AppUsageRecord(
                    packageName = item["packageName"] as? String ?: "",
                    appName = item["appName"] as? String ?: "Aplikasi",
                    durationMillis = (item["durationMillis"] as? Number)?.toLong() ?: 0L,
                    lastTimeUsedMillis = (item["lastTimeUsedMillis"] as? Number)?.toLong() ?: 0L
                )
            }.sortedByDescending { it.durationMillis }
            trySend(records)
        }
        awaitClose { registration.remove() }
    }

    /**
     * Mengunggah status aktivitas foreground, screen time harian, dan baterai dari HP Anak.
     */
    suspend fun pushChildActivitySnapshot(
        childId: String,
        currentAppName: String,
        currentAppPackage: String,
        batteryLevel: Int,
        isCharging: Boolean,
        usageList: List<AppUsageRecord>
    ) {
        val totalScreenTime = usageList.sumOf { it.durationMillis }
        val now = System.currentTimeMillis()

        val statusUpdate = mapOf(
            "isOnline" to true,
            "batteryLevel" to batteryLevel,
            "isCharging" to isCharging,
            "currentAppName" to currentAppName,
            "currentAppPackage" to currentAppPackage,
            "totalScreenTimeMillis" to totalScreenTime,
            "lastHeartbeatMillis" to now
        )

        val appsPayload = usageList.sortedByDescending { it.durationMillis }.map { record ->
            mapOf(
                "packageName" to record.packageName,
                "appName" to record.appName,
                "durationMillis" to record.durationMillis,
                "lastTimeUsedMillis" to record.lastTimeUsedMillis
            )
        }

        val usageDoc = childrenCollection
            .document(childId)
            .collection("daily_usage")
            .document(todayDateKey())

        firestore.runBatch { batch ->
            batch.set(childrenCollection.document(childId), statusUpdate, SetOptions.merge())
            batch.set(
                usageDoc,
                mapOf(
                    "date" to todayDateKey(),
                    "totalDurationMillis" to totalScreenTime,
                    "updatedAtMillis" to now,
                    "apps" to appsPayload
                ),
                SetOptions.merge()
            )
        }.await()
    }

    /**
     * Mengunggah lokasi GPS dan alamat lengkap hasil Geocoder dari HP Anak.
     */
    suspend fun pushChildLocation(childId: String, location: ChildLocation) {
        val payload = mapOf(
            "isOnline" to true,
            "lastHeartbeatMillis" to System.currentTimeMillis(),
            "location" to mapOf(
                "latitude" to location.latitude,
                "longitude" to location.longitude,
                "address" to location.address,
                "accuracyMeters" to location.accuracyMeters,
                "updatedAtMillis" to location.updatedAtMillis
            )
        )
        childrenCollection.document(childId).set(payload, SetOptions.merge()).await()
    }

    suspend fun updateChildFcmToken(childId: String, token: String) {
        childrenCollection.document(childId)
            .set(mapOf("fcmToken" to token), SetOptions.merge())
            .await()
    }

    suspend fun setChildOffline(childId: String) {
        childrenCollection.document(childId)
            .set(mapOf("isOnline" to false), SetOptions.merge())
            .await()
    }

    /**
     * Mengirim peringatan jarak jauh (status = SENT) dari HP Orang Tua.
     */
    suspend fun sendWarning(
        childId: String,
        parentUid: String,
        message: String
    ): Result<WarningMessage> = runCatching {
        val cleanMsg = message.trim()
        require(cleanMsg.isNotEmpty()) { "Pesan peringatan tidak boleh kosong." }

        val docRef = warningsCollection.document()
        val now = System.currentTimeMillis()
        val payload = mapOf(
            "id" to docRef.id,
            "childId" to childId,
            "parentUid" to parentUid,
            "message" to cleanMsg,
            "status" to WarningStatus.SENT.value,
            "sentAtMillis" to now,
            "acknowledgedAtMillis" to null
        )
        docRef.set(payload).await()

        WarningMessage(
            id = docRef.id,
            childId = childId,
            parentUid = parentUid,
            message = cleanMsg,
            status = WarningStatus.SENT,
            sentAtMillis = now
        )
    }

    /**
     * Mengubah status peringatan menjadi ACKNOWLEDGED saat anak menekan "Saya Mengerti".
     */
    suspend fun acknowledgeWarning(warningId: String): Result<Unit> = runCatching {
        warningsCollection.document(warningId).update(
            mapOf(
                "status" to WarningStatus.ACKNOWLEDGED.value,
                "acknowledgedAtMillis" to System.currentTimeMillis()
            )
        ).await()
    }

    /**
     * Mengamati riwayat peringatan yang dikirim orang tua secara real-time.
     */
    fun observeWarningsForChild(childId: String): Flow<List<WarningMessage>> = callbackFlow {
        val registration = warningsCollection
            .whereEqualTo("childId", childId)
            .orderBy("sentAtMillis", Query.Direction.DESCENDING)
            .limit(30)
            .addSnapshotListener { snapshot, error ->
                if (error != null) {
                    close(error)
                    return@addSnapshotListener
                }
                val list = snapshot?.documents?.map { doc ->
                    WarningMessage(
                        id = doc.id,
                        childId = doc.getString("childId") ?: childId,
                        parentUid = doc.getString("parentUid") ?: "",
                        message = doc.getString("message") ?: "",
                        status = WarningStatus.fromString(doc.getString("status")),
                        sentAtMillis = doc.getLong("sentAtMillis") ?: 0L,
                        acknowledgedAtMillis = doc.getLong("acknowledgedAtMillis")
                    )
                }.orEmpty()
                trySend(list)
            }
        awaitClose { registration.remove() }
    }

    private fun generateSixDigitCode(): String =
        Random.nextInt(100_000, 999_999).toString()

    private fun mapDocToChildProfile(data: Map<String, Any>?, docId: String): ChildProfile? {
        if (data == null) return null
        @Suppress("UNCHECKED_CAST")
        val locMap = data["location"] as? Map<String, Any?>
        val location = ChildLocation(
            latitude = (locMap?.get("latitude") as? Number)?.toDouble() ?: -6.2088,
            longitude = (locMap?.get("longitude") as? Number)?.toDouble() ?: 106.8456,
            address = locMap?.get("address") as? String ?: "Alamat belum tersedia",
            accuracyMeters = (locMap?.get("accuracyMeters") as? Number)?.toFloat() ?: 0f,
            updatedAtMillis = (locMap?.get("updatedAtMillis") as? Number)?.toLong() ?: 0L
        )
        return ChildProfile(
            childId = docId,
            parentUid = data["parentUid"] as? String ?: "",
            childDeviceUid = data["childDeviceUid"] as? String ?: "",
            name = data["name"] as? String ?: "Anak",
            age = (data["age"] as? Number)?.toInt() ?: 10,
            pairingCode = data["pairingCode"] as? String ?: "",
            isPaired = data["isPaired"] as? Boolean ?: false,
            isOnline = data["isOnline"] as? Boolean ?: false,
            batteryLevel = (data["batteryLevel"] as? Number)?.toInt() ?: 100,
            isCharging = data["isCharging"] as? Boolean ?: false,
            currentAppName = data["currentAppName"] as? String ?: "Layar Beranda",
            currentAppPackage = data["currentAppPackage"] as? String ?: "",
            totalScreenTimeMillis = (data["totalScreenTimeMillis"] as? Number)?.toLong() ?: 0L,
            lastHeartbeatMillis = (data["lastHeartbeatMillis"] as? Number)?.toLong() ?: 0L,
            fcmToken = data["fcmToken"] as? String ?: "",
            location = location
        )
    }
}
