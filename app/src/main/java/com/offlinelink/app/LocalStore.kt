package com.offlinelink.app

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

internal class LocalStore(context: Context) : SQLiteOpenHelper(context, "offlinelink.db", null, 4) {
    override fun onConfigure(db: SQLiteDatabase) {
        db.setForeignKeyConstraintsEnabled(true)
    }

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE profile (slot INTEGER PRIMARY KEY CHECK(slot=1), id TEXT NOT NULL, name TEXT NOT NULL, registered_at INTEGER NOT NULL)")
        db.execSQL("CREATE TABLE peers (id TEXT PRIMARY KEY, name TEXT NOT NULL, relationship TEXT NOT NULL, last_activity INTEGER NOT NULL DEFAULT 0)")
        db.execSQL("""
            CREATE TABLE messages (
                peer_id TEXT NOT NULL REFERENCES peers(id),
                id TEXT NOT NULL,
                outgoing INTEGER NOT NULL CHECK(outgoing IN (0, 1)),
                body BLOB NOT NULL,
                created_at INTEGER NOT NULL,
                delivery TEXT NOT NULL,
                PRIMARY KEY(peer_id, id, outgoing)
            )
        """.trimIndent())
        db.execSQL("CREATE INDEX conversation_order ON messages(peer_id, created_at)")
        db.execSQL("CREATE TABLE contact_outbox (peer_id TEXT NOT NULL REFERENCES peers(id), id TEXT PRIMARY KEY, kind TEXT NOT NULL)")
        db.execSQL("CREATE TABLE contact_receipts (peer_id TEXT NOT NULL, id TEXT NOT NULL, PRIMARY KEY(peer_id, id))")
        createCalls(db)
        createFriendDevices(db)
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        check(oldVersion in 1..3 && newVersion == 4)
        if (oldVersion == 1) createCalls(db)
        else db.execSQL("ALTER TABLE calls ADD COLUMN mode TEXT NOT NULL DEFAULT 'WALKIE_TALKIE'")
        if (oldVersion < 3) createFriendDevices(db)
    }

    private fun createFriendDevices(db: SQLiteDatabase) {
        db.execSQL("""
            CREATE TABLE friend_devices (
                address TEXT PRIMARY KEY NOT NULL,
                peer_id TEXT UNIQUE NOT NULL REFERENCES peers(id)
            )
        """.trimIndent())
    }

    fun rememberFriendDevice(address: String, peerId: String) {
        writableDatabase.insertWithOnConflict("friend_devices", null, ContentValues().apply {
            put("address", address)
            put("peer_id", peerId)
        }, SQLiteDatabase.CONFLICT_REPLACE)
    }

    fun friendDevices(): Map<String, String> = readableDatabase.rawQuery(
        "SELECT address, peer_id FROM friend_devices JOIN peers ON peers.id=friend_devices.peer_id WHERE relationship='FRIEND'",
        null
    ).use {
        buildMap { while (it.moveToNext()) put(it.getString(0), it.getString(1)) }
    }

    private fun createCalls(db: SQLiteDatabase) {
        db.execSQL("""
            CREATE TABLE calls (
                id TEXT NOT NULL,
                peer_id TEXT NOT NULL REFERENCES peers(id),
                outgoing INTEGER NOT NULL CHECK(outgoing IN (0, 1)),
                started_at INTEGER NOT NULL,
                duration INTEGER NOT NULL,
                result TEXT NOT NULL,
                mode TEXT NOT NULL DEFAULT 'WALKIE_TALKIE',
                PRIMARY KEY(peer_id, id, outgoing)
            )
        """.trimIndent())
        db.execSQL("CREATE INDEX call_order ON calls(started_at)")
    }

    fun saveCall(call: CallRecord) {
        writableDatabase.insertWithOnConflict("calls", null, ContentValues().apply {
            put("id", call.id)
            put("peer_id", call.peer.id)
            put("outgoing", if (call.outgoing) 1 else 0)
            put("started_at", call.startedAt)
            put("duration", call.durationMillis)
            put("result", call.result.name)
            put("mode", call.mode.name)
        }, SQLiteDatabase.CONFLICT_IGNORE)
    }

    fun calls(): List<CallRecord> = readableDatabase.rawQuery(
        "SELECT calls.id, peer_id, name, outgoing, started_at, duration, result, mode FROM calls JOIN peers ON peer_id=peers.id ORDER BY started_at DESC",
        null
    ).use {
        buildList {
            while (it.moveToNext()) {
                add(CallRecord(it.getString(0), Peer(it.getString(1), it.getString(2)), it.getInt(3) == 1,
                    it.getLong(4), it.getLong(5), CallResult.valueOf(it.getString(6)), VoiceMode.valueOf(it.getString(7))))
            }
        }
    }

    fun profile(): Profile? = readableDatabase.rawQuery("SELECT id, name, registered_at FROM profile", null).use {
        if (it.moveToFirst()) Profile(it.getString(0), it.getString(1), it.getLong(2)) else null
    }

    fun register(name: String): Profile {
        val profile = Profile(Identity.deviceId(), name, System.currentTimeMillis())
        writableDatabase.insertOrThrow("profile", null, ContentValues().apply {
            put("slot", 1)
            put("id", profile.id)
            put("name", profile.name)
            put("registered_at", profile.registeredAt)
        })
        return profile
    }

    fun contact(id: String): Contact? = readableDatabase.rawQuery(
        "SELECT id, name, relationship, last_activity FROM peers WHERE id=?", arrayOf(id)
    ).use { if (it.moveToFirst()) Contact(Peer(it.getString(0), it.getString(1)), Relationship.valueOf(it.getString(2)), it.getLong(3)) else null }

    fun contacts(): List<Contact> = readableDatabase.rawQuery(
        "SELECT id, name, relationship, last_activity FROM peers ORDER BY name COLLATE NOCASE", null
    ).use {
        buildList {
            while (it.moveToNext()) add(Contact(Peer(it.getString(0), it.getString(1)), Relationship.valueOf(it.getString(2)), it.getLong(3)))
        }
    }

    fun saveRelationship(peer: Peer, relationship: Relationship) {
        val values = ContentValues().apply {
            put("name", peer.name)
            put("relationship", relationship.name)
        }
        if (writableDatabase.update("peers", values, "id=?", arrayOf(peer.id)) == 0) {
            values.put("id", peer.id)
            writableDatabase.insertOrThrow("peers", null, values)
        }
    }

    fun queueContactAction(peer: Peer, relationship: Relationship, packet: Packet) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            saveRelationship(peer, relationship)
            db.insertOrThrow("contact_outbox", null, ContentValues().apply {
                put("peer_id", peer.id)
                put("id", packet.reference)
                put("kind", packet.kind.name)
            })
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    fun pendingContactActions(peerId: String): List<Packet> = readableDatabase.rawQuery(
        "SELECT kind, id FROM contact_outbox WHERE peer_id=? ORDER BY rowid", arrayOf(peerId)
    ).use {
        buildList { while (it.moveToNext()) add(Packet(Kind.valueOf(it.getString(0)), it.getString(1))) }
    }

    fun acknowledgeContactAction(peerId: String, id: String) {
        writableDatabase.delete("contact_outbox", "peer_id=? AND id=?", arrayOf(peerId, id))
    }

    fun receiveContactAction(localId: String, peer: Peer, packet: Packet) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            val firstReceipt = db.insertWithOnConflict("contact_receipts", null, ContentValues().apply {
                put("peer_id", peer.id)
                put("id", packet.reference)
            }, SQLiteDatabase.CONFLICT_IGNORE) != -1L
            if (firstReceipt) {
                val current = contact(peer.id)?.relationship
                val next = incomingFriendAction(current, packet.kind, keepOutgoing = localId < peer.id)
                if (next != null) saveRelationship(peer, next)
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    // The endpoint persists incoming text before acknowledging delivery.
    fun saveMessage(message: Message): Boolean {
        val db = writableDatabase
        db.beginTransaction()
        try {
            val inserted = db.insertWithOnConflict("messages", null, ContentValues().apply {
                put("peer_id", message.peerId)
                put("id", message.id)
                put("outgoing", if (message.outgoing) 1 else 0)
                put("body", MessageCipher.encrypt(message))
                put("created_at", message.createdAt)
                put("delivery", message.delivery.name)
            }, SQLiteDatabase.CONFLICT_IGNORE)
            if (inserted != -1L && !message.outgoing) markActivity(message.peerId)
            db.setTransactionSuccessful()
            return inserted != -1L
        } finally {
            db.endTransaction()
        }
    }

    fun setDelivery(peerId: String, messageId: String, state: Delivery): Boolean {
        val previous = when (state) {
            Delivery.SENT -> "'SENDING'"
            Delivery.DELIVERED, Delivery.FAILED -> "'SENDING','SENT'"
            Delivery.SENDING -> return false
        }
        val db = writableDatabase
        db.beginTransaction()
        try {
            val changed = db.update("messages", ContentValues().apply { put("delivery", state.name) },
                "peer_id=? AND id=? AND outgoing=1 AND delivery IN ($previous)", arrayOf(peerId, messageId)) > 0
            if (changed && state == Delivery.DELIVERED) markActivity(peerId)
            db.setTransactionSuccessful()
            return changed
        } finally {
            db.endTransaction()
        }
    }

    fun failInterruptedMessages() {
        writableDatabase.execSQL("UPDATE messages SET delivery='FAILED' WHERE outgoing=1 AND delivery IN ('SENDING','SENT')")
    }

    fun conversations(): List<ConversationSummary> = readableDatabase.rawQuery(
        """
        SELECT p.id, p.name, m.id, m.outgoing, m.body, m.created_at
        FROM peers p
        JOIN messages m ON m.rowid = (
            SELECT rowid FROM messages WHERE peer_id = p.id ORDER BY created_at DESC, rowid DESC LIMIT 1
        )
        ORDER BY m.created_at DESC, m.rowid DESC
        """.trimIndent(), null
    ).use {
        buildList {
            while (it.moveToNext()) {
                val peer = Peer(it.getString(0), it.getString(1))
                val outgoing = it.getInt(3) == 1
                val preview = MessageCipher.decrypt(peer.id, it.getString(2), outgoing, it.getBlob(4))
                add(ConversationSummary(peer, preview, outgoing, it.getLong(5)))
            }
        }
    }

    fun messages(peerId: String): List<Message> = readableDatabase.rawQuery(
        "SELECT id, outgoing, body, created_at, delivery FROM messages WHERE peer_id=? ORDER BY created_at, rowid",
        arrayOf(peerId)
    ).use {
        buildList {
            while (it.moveToNext()) {
                val id = it.getString(0)
                val outgoing = it.getInt(1) == 1
                val body = MessageCipher.decrypt(peerId, id, outgoing, it.getBlob(2))
                add(Message(id, peerId, outgoing, body, it.getLong(3), Delivery.valueOf(it.getString(4))))
            }
        }
    }

    private fun markActivity(peerId: String) {
        writableDatabase.execSQL("UPDATE peers SET last_activity=? WHERE id=?", arrayOf(System.currentTimeMillis(), peerId))
    }
}

private object MessageCipher {
    private const val alias = "offlinelink-message-storage"
    private val key: SecretKey by lazy {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        store.getKey(alias, null) as? SecretKey ?: KeyGenerator.getInstance(
            KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore"
        ).apply {
            init(KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build())
        }.generateKey()
    }

    fun encrypt(message: Message): ByteArray {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key)
        cipher.updateAAD(aad(message.peerId, message.id, message.outgoing))
        return cipher.iv + cipher.doFinal(message.body.toByteArray(Charsets.UTF_8))
    }

    fun decrypt(peerId: String, id: String, outgoing: Boolean, encrypted: ByteArray): String {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, encrypted, 0, 12))
        cipher.updateAAD(aad(peerId, id, outgoing))
        return cipher.doFinal(encrypted, 12, encrypted.size - 12).toString(Charsets.UTF_8)
    }

    private fun aad(peerId: String, id: String, outgoing: Boolean) =
        "$peerId/$id/$outgoing".toByteArray(Charsets.UTF_8)
}
