package com.kchat.app

import com.google.firebase.Timestamp
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.ListenerRegistration
import com.google.firebase.firestore.Query

data class ChatProfile(
    val userId: String,
    val username: String,
    val displayName: String,
)

data class ChatConversation(
    val id: String,
    val kind: String,
    val title: String,
    val memberIds: List<String>,
    val lastMessageText: String?,
    val updatedAt: Long,
)

data class ChatMessage(
    val id: String,
    val senderId: String,
    val senderName: String,
    val body: String,
    val kind: String,
    val roomName: String?,
    val createdAt: Long,
)

class ChatRepository(private val db: FirebaseFirestore) {
    fun observeProfile(userId: String, onResult: (ChatProfile?) -> Unit): ListenerRegistration =
        db.collection("users").document(userId).addSnapshotListener { snapshot, _ ->
            onResult(snapshot?.takeIf { it.exists() }?.toProfile(userId))
        }

    fun saveProfile(
        userId: String,
        usernameInput: String,
        displayNameInput: String,
        onResult: (Result<ChatProfile>) -> Unit,
    ) {
        val username = usernameInput.trim().lowercase()
        val displayName = displayNameInput.trim()
        if (!username.matches(Regex("^[a-z0-9_]{3,24}$"))) {
            onResult(Result.failure(IllegalArgumentException("Username must be 3–24 characters: letters, numbers, or underscore.")))
            return
        }
        if (displayName.length !in 2..40) {
            onResult(Result.failure(IllegalArgumentException("Display name must be 2–40 characters.")))
            return
        }

        val userRef = db.collection("users").document(userId)
        val usernameRef = db.collection("usernames").document(username)
        db.runTransaction { transaction ->
            val existing = transaction.get(usernameRef)
            val existingOwner = existing.getString("userId")
            if (existing.exists() && existingOwner != userId) {
                throw IllegalArgumentException("That username is already taken.")
            }
            transaction.set(userRef, mapOf(
                "userId" to userId,
                "username" to username,
                "displayName" to displayName,
                "createdAt" to FieldValue.serverTimestamp(),
            ))
            transaction.set(usernameRef, mapOf("userId" to userId))
            ChatProfile(userId, username, displayName)
        }.addOnSuccessListener { onResult(Result.success(it)) }
            .addOnFailureListener { onResult(Result.failure(it)) }
    }

    fun observeConversations(
        userId: String,
        onResult: (Result<List<ChatConversation>>) -> Unit,
    ): ListenerRegistration =
        db.collection("conversations")
            .whereArrayContains("memberIds", userId)
            .addSnapshotListener { snapshot, error ->
                if (error != null) {
                    onResult(Result.failure(error))
                } else {
                    val values = snapshot?.documents.orEmpty()
                        .mapNotNull { it.toConversation(userId) }
                        .sortedByDescending { it.updatedAt }
                    onResult(Result.success(values))
                }
            }

    fun observeMessages(
        conversationId: String,
        onResult: (Result<List<ChatMessage>>) -> Unit,
    ): ListenerRegistration =
        db.collection("conversations").document(conversationId)
            .collection("messages")
            .orderBy("createdAt", Query.Direction.ASCENDING)
            .limitToLast(200)
            .addSnapshotListener { snapshot, error ->
                if (error != null) {
                    onResult(Result.failure(error))
                } else {
                    onResult(Result.success(snapshot?.documents.orEmpty().mapNotNull { it.toMessage() }))
                }
            }

    fun createDirectConversation(
        currentUserId: String,
        currentProfile: ChatProfile,
        targetUsername: String,
        onResult: (Result<ChatConversation>) -> Unit,
    ) {
        if (targetUsername.isBlank()) {
            onResult(Result.failure(IllegalArgumentException("Enter a username.")))
            return
        }
        db.collection("users").whereEqualTo("username", targetUsername.lowercase()).limit(1).get()
            .addOnSuccessListener { people ->
                val person = people.documents.firstOrNull()
                if (person == null) {
                    onResult(Result.failure(IllegalArgumentException("No K-Chat user has that username.")))
                    return@addOnSuccessListener
                }
                val targetId = person.id
                if (targetId == currentUserId) {
                    onResult(Result.failure(IllegalArgumentException("You cannot start a chat with yourself.")))
                    return@addOnSuccessListener
                }
                val targetName = person.getString("displayName") ?: targetUsername
                db.collection("conversations").whereArrayContains("memberIds", currentUserId).get()
                    .addOnSuccessListener { existing ->
                        val ids = setOf(currentUserId, targetId)
                        val current = existing.documents.firstOrNull {
                            it.getString("kind") == "direct" &&
                                (it.get("memberIds") as? List<*>)?.filterIsInstance<String>()?.toSet() == ids
                        }
                        if (current != null) {
                            onResult(Result.success(current.toConversation(currentUserId)!!))
                        } else {
                            val data = conversationData(
                                kind = "direct",
                                title = "",
                                creatorId = currentUserId,
                                memberIds = listOf(currentUserId, targetId),
                                memberNames = mapOf(currentUserId to currentProfile.displayName, targetId to targetName),
                            )
                            db.collection("conversations").add(data)
                                .addOnSuccessListener { reference ->
                                    onResult(Result.success(ChatConversation(
                                        id = reference.id,
                                        kind = "direct",
                                        title = targetName,
                                        memberIds = listOf(currentUserId, targetId),
                                        lastMessageText = null,
                                        updatedAt = System.currentTimeMillis(),
                                    )))
                                }
                                .addOnFailureListener { onResult(Result.failure(it)) }
                        }
                    }
                    .addOnFailureListener { onResult(Result.failure(it)) }
            }
            .addOnFailureListener { onResult(Result.failure(it)) }
    }

    fun createGroupConversation(
        currentUserId: String,
        currentProfile: ChatProfile,
        groupName: String,
        usernames: List<String>,
        onResult: (Result<ChatConversation>) -> Unit,
    ) {
        if (groupName.length !in 2..48) {
            onResult(Result.failure(IllegalArgumentException("Group name must be 2–48 characters.")))
            return
        }
        val normalizedNames = usernames.map { it.trim().removePrefix("@").lowercase() }
            .filter { it.isNotBlank() && it != currentProfile.username }
            .distinct()
        if (normalizedNames.isEmpty()) {
            onResult(Result.failure(IllegalArgumentException("Add at least one other username.")))
            return
        }
        if (normalizedNames.size > 39) {
            onResult(Result.failure(IllegalArgumentException("A group can have up to 40 people.")))
            return
        }

        val memberIds = mutableListOf(currentUserId)
        val memberNames = mutableMapOf(currentUserId to currentProfile.displayName)
        fun resolve(index: Int) {
            if (index == normalizedNames.size) {
                val data = conversationData("group", groupName, currentUserId, memberIds, memberNames)
                db.collection("conversations").add(data)
                    .addOnSuccessListener { reference ->
                        onResult(Result.success(ChatConversation(
                            id = reference.id,
                            kind = "group",
                            title = groupName,
                            memberIds = memberIds,
                            lastMessageText = null,
                            updatedAt = System.currentTimeMillis(),
                        )))
                    }
                    .addOnFailureListener { onResult(Result.failure(it)) }
                return
            }
            db.collection("users").whereEqualTo("username", normalizedNames[index]).limit(1).get()
                .addOnSuccessListener { result ->
                    val person = result.documents.firstOrNull()
                    if (person == null) {
                        onResult(Result.failure(IllegalArgumentException("@${normalizedNames[index]} is not a K-Chat user.")))
                    } else {
                        memberIds.add(person.id)
                        memberNames[person.id] = person.getString("displayName") ?: normalizedNames[index]
                        resolve(index + 1)
                    }
                }
                .addOnFailureListener { onResult(Result.failure(it)) }
        }
        resolve(0)
    }

    fun sendTextMessage(
        conversationId: String,
        senderId: String,
        senderName: String,
        body: String,
        onResult: (Result<Unit>) -> Unit,
    ) {
        val trimmed = body.trim()
        if (trimmed.isEmpty() || trimmed.length > 4000) {
            onResult(Result.failure(IllegalArgumentException("Message must be 1–4,000 characters.")))
            return
        }
        writeMessage(conversationId, senderId, senderName, trimmed, "text", null, onResult)
    }

    fun sendCallInvite(
        conversationId: String,
        senderId: String,
        senderName: String,
        roomName: String,
        audioOnly: Boolean,
        onResult: (Result<Unit>) -> Unit,
    ) {
        val body = if (audioOnly) "Audio call invitation" else "Video call invitation"
        writeMessage(conversationId, senderId, senderName, body, "call", roomName, onResult)
    }

    private fun writeMessage(
        conversationId: String,
        senderId: String,
        senderName: String,
        body: String,
        kind: String,
        roomName: String?,
        onResult: (Result<Unit>) -> Unit,
    ) {
        val conversationRef = db.collection("conversations").document(conversationId)
        val messageRef = conversationRef.collection("messages").document()
        val message = mutableMapOf<String, Any>(
            "senderId" to senderId,
            "senderName" to senderName,
            "body" to body,
            "kind" to kind,
            "createdAt" to FieldValue.serverTimestamp(),
        )
        if (roomName != null) message["roomName"] = roomName
        val batch = db.batch()
        batch.set(messageRef, message)
        batch.update(conversationRef, mapOf(
            "lastMessageText" to body,
            "updatedAt" to FieldValue.serverTimestamp(),
        ))
        batch.commit()
            .addOnSuccessListener { onResult(Result.success(Unit)) }
            .addOnFailureListener { onResult(Result.failure(it)) }
    }

    private fun conversationData(
        kind: String,
        title: String,
        creatorId: String,
        memberIds: List<String>,
        memberNames: Map<String, String>,
    ): Map<String, Any> = mapOf(
        "kind" to kind,
        "title" to title,
        "createdBy" to creatorId,
        "memberIds" to memberIds.distinct(),
        "memberNames" to memberNames,
        "lastMessageText" to "",
        "createdAt" to FieldValue.serverTimestamp(),
        "updatedAt" to FieldValue.serverTimestamp(),
    )
}

private fun DocumentSnapshot.toProfile(userId: String) = ChatProfile(
    userId = userId,
    username = getString("username").orEmpty(),
    displayName = getString("displayName").orEmpty(),
)

private fun DocumentSnapshot.toConversation(currentUserId: String): ChatConversation? {
    val memberIds = (get("memberIds") as? List<*>)?.filterIsInstance<String>() ?: return null
    if (currentUserId !in memberIds) return null
    val kind = getString("kind") ?: "direct"
    val title = if (kind == "group") {
        getString("title") ?: "Group"
    } else {
        val names = (get("memberNames") as? Map<*, *>)?.entries
            ?.mapNotNull { (key, value) -> if (key is String && value is String) key to value else null }
            ?.toMap()
            .orEmpty()
        names[memberIds.firstOrNull { it != currentUserId }].orEmpty().ifBlank { "Private chat" }
    }
    val updatedAt = (get("updatedAt") as? Timestamp)?.toDate()?.time ?: 0L
    return ChatConversation(
        id = id,
        kind = kind,
        title = title,
        memberIds = memberIds,
        lastMessageText = getString("lastMessageText")?.ifBlank { null },
        updatedAt = updatedAt,
    )
}

private fun DocumentSnapshot.toMessage(): ChatMessage? {
    val senderId = getString("senderId") ?: return null
    return ChatMessage(
        id = id,
        senderId = senderId,
        senderName = getString("senderName") ?: "K-Chat user",
        body = getString("body").orEmpty(),
        kind = getString("kind") ?: "text",
        roomName = getString("roomName"),
        createdAt = (get("createdAt") as? Timestamp)?.toDate()?.time ?: System.currentTimeMillis(),
    )
}
