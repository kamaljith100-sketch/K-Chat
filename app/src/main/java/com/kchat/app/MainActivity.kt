package com.kchat.app

import android.Manifest
import android.content.pm.PackageManager
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.core.content.ContextCompat
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.Chat
import androidx.compose.material.icons.filled.Group
import androidx.compose.material.icons.filled.Logout
import androidx.compose.material.icons.filled.VideoCall
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.google.firebase.FirebaseApp
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.FirebaseUser
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.ListenerRegistration
import org.jitsi.meet.sdk.JitsiMeetActivity
import org.jitsi.meet.sdk.JitsiMeetConferenceOptions
import org.jitsi.meet.sdk.JitsiMeetUserInfo
import java.net.URL
import java.util.UUID

class MainActivity : ComponentActivity() {
    private data class PendingCall(
        val roomName: String,
        val displayName: String,
        val audioOnly: Boolean,
    )

    private var pendingCall: PendingCall? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val firebaseConfigured = FirebaseApp.initializeApp(this) != null
        setContent {
            MaterialTheme {
                if (!firebaseConfigured) {
                    FirebaseSetupScreen()
                } else {
                    ChatApplication(
                        auth = FirebaseAuth.getInstance(),
                        db = FirebaseFirestore.getInstance(),
                        onStartCall = ::startCall,
                    )
                }
            }
        }
    }

    private fun startCall(roomName: String, displayName: String, audioOnly: Boolean) {
        val requiredPermissions = if (audioOnly) {
            arrayOf(Manifest.permission.RECORD_AUDIO)
        } else {
            arrayOf(Manifest.permission.RECORD_AUDIO, Manifest.permission.CAMERA)
        }
        val missingPermissions = requiredPermissions.filter {
            ContextCompat.checkSelfPermission(this, it) != PackageManager.PERMISSION_GRANTED
        }
        if (missingPermissions.isNotEmpty()) {
            pendingCall = PendingCall(roomName, displayName, audioOnly)
            requestPermissions(missingPermissions.toTypedArray(), CALL_PERMISSION_REQUEST)
            return
        }
        launchCall(PendingCall(roomName, displayName, audioOnly))
    }

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray,
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode != CALL_PERMISSION_REQUEST) return
        val call = pendingCall
        pendingCall = null
        if (call == null) return
        if (grantResults.isNotEmpty() && grantResults.all { it == PackageManager.PERMISSION_GRANTED }) {
            launchCall(call)
        } else {
            Toast.makeText(this, "Allow microphone${if (call.audioOnly) "" else " and camera"} access to start the call.", Toast.LENGTH_LONG).show()
        }
    }

    private fun launchCall(call: PendingCall) {
        val options = JitsiMeetConferenceOptions.Builder()
            .setServerURL(URL("https://meet.jit.si"))
            .setRoom(call.roomName)
            .setUserInfo(JitsiMeetUserInfo(Bundle().apply {
                putString("displayName", call.displayName)
            }))
            .setAudioOnly(call.audioOnly)
            .build()
        JitsiMeetActivity.launch(this, options)
    }

    companion object {
        private const val CALL_PERMISSION_REQUEST = 712
    }
}

@Composable
private fun FirebaseSetupScreen() {
    Column(
        modifier = Modifier.fillMaxSize().padding(28.dp),
        verticalArrangement = Arrangement.Center,
    ) {
        Text("K-Chat", style = MaterialTheme.typography.headlineLarge, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(12.dp))
        Text("Firebase is not connected yet.")
        Spacer(Modifier.height(8.dp))
        Text(
            "Add your Firebase Android configuration at app/google-services.json, enable Email/Password sign-in, and deploy firestore.rules to activate accounts and private/group chat.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun ChatApplication(
    auth: FirebaseAuth,
    db: FirebaseFirestore,
    onStartCall: (String, String, Boolean) -> Unit,
) {
    val repository = remember(db) { ChatRepository(db) }
    var currentUser by remember { mutableStateOf(auth.currentUser) }
    var profile by remember { mutableStateOf<ChatProfile?>(null) }
    var profileLoaded by remember { mutableStateOf(false) }
    var selectedConversation by remember { mutableStateOf<ChatConversation?>(null) }
    var showNewConversation by remember { mutableStateOf(false) }

    DisposableEffect(auth) {
        val listener = FirebaseAuth.AuthStateListener { currentUser = it.currentUser }
        auth.addAuthStateListener(listener)
        onDispose { auth.removeAuthStateListener(listener) }
    }

    DisposableEffect(currentUser?.uid) {
        val user = currentUser
        if (user == null) {
            profile = null
            profileLoaded = true
            onDispose { }
        } else {
            profileLoaded = false
            val registration = repository.observeProfile(user.uid) { result ->
                profile = result
                profileLoaded = true
            }
            onDispose { registration.remove() }
        }
    }

    when {
        currentUser == null -> AuthScreen(auth)
        !profileLoaded -> LoadingScreen()
        profile == null -> ProfileSetupScreen(
            user = currentUser!!,
            repository = repository,
            onSaved = { profile = it },
        )
        selectedConversation != null -> ChatRoomScreen(
            conversation = selectedConversation!!,
            currentUser = currentUser!!,
            profile = profile!!,
            repository = repository,
            onBack = { selectedConversation = null },
            onStartCall = onStartCall,
        )
        else -> ConversationListScreen(
            user = currentUser!!,
            profile = profile!!,
            repository = repository,
            onOpen = { selectedConversation = it },
            onNew = { showNewConversation = true },
            onSignOut = { auth.signOut() },
        )
    }

    if (showNewConversation && currentUser != null && profile != null) {
        NewConversationDialog(
            user = currentUser!!,
            profile = profile!!,
            repository = repository,
            onDismiss = { showNewConversation = false },
            onCreated = {
                showNewConversation = false
                selectedConversation = it
            },
        )
    }
}

@Composable
private fun LoadingScreen() {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        CircularProgressIndicator()
    }
}

@Composable
private fun AuthScreen(auth: FirebaseAuth) {
    var isCreatingAccount by remember { mutableStateOf(false) }
    var email by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    var loading by remember { mutableStateOf(false) }

    Column(
        modifier = Modifier.fillMaxSize().imePadding().padding(horizontal = 24.dp),
        verticalArrangement = Arrangement.Center,
    ) {
        Text("K-Chat", style = MaterialTheme.typography.headlineLarge, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(8.dp))
        Text(
            if (isCreatingAccount) "Create an account to start private conversations."
            else "Sign in to continue your conversations.",
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(24.dp))
        OutlinedTextField(
            value = email,
            onValueChange = { email = it.trim() },
            modifier = Modifier.fillMaxWidth(),
            label = { Text("Email") },
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email),
            singleLine = true,
        )
        Spacer(Modifier.height(12.dp))
        OutlinedTextField(
            value = password,
            onValueChange = { password = it },
            modifier = Modifier.fillMaxWidth(),
            label = { Text("Password") },
            visualTransformation = PasswordVisualTransformation(),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
            singleLine = true,
        )
        if (error != null) {
            Spacer(Modifier.height(8.dp))
            Text(error!!, color = MaterialTheme.colorScheme.error)
        }
        Spacer(Modifier.height(18.dp))
        Button(
            onClick = {
                loading = true
                error = null
                val task = if (isCreatingAccount) {
                    auth.createUserWithEmailAndPassword(email, password)
                } else {
                    auth.signInWithEmailAndPassword(email, password)
                }
                task.addOnCompleteListener {
                    loading = false
                    if (!it.isSuccessful) {
                        val details = it.exception?.localizedMessage.orEmpty()
                        error = when {
                            details.contains("CONFIGURATION_NOT_FOUND", ignoreCase = true) ||
                                details.contains("OPERATION_NOT_ALLOWED", ignoreCase = true) ->
                                "Email/Password sign-in is not enabled for this Firebase project. Enable it in Firebase Console → Authentication → Sign-in method, then try again."
                            details.contains("EMAIL_EXISTS", ignoreCase = true) ->
                                "An account already uses this email. Choose Sign in instead."
                            details.contains("WEAK_PASSWORD", ignoreCase = true) ->
                                "Choose a stronger password and try again."
                            else -> details.ifBlank { "Sign in failed. Check your connection and try again." }
                        }
                    }
                }
            },
            modifier = Modifier.fillMaxWidth(),
            enabled = email.contains("@") && password.length >= 6 && !loading,
        ) {
            if (loading) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
            else Text(if (isCreatingAccount) "Create account" else "Sign in")
        }
        TextButton(onClick = {
            isCreatingAccount = !isCreatingAccount
            error = null
        }, modifier = Modifier.align(Alignment.CenterHorizontally)) {
            Text(if (isCreatingAccount) "Already registered? Sign in" else "New to K-Chat? Create account")
        }
    }
}

@Composable
private fun ProfileSetupScreen(
    user: FirebaseUser,
    repository: ChatRepository,
    onSaved: (ChatProfile) -> Unit,
) {
    var displayName by remember { mutableStateOf("") }
    var username by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    var saving by remember { mutableStateOf(false) }

    Column(
        modifier = Modifier.fillMaxSize().imePadding().padding(24.dp),
        verticalArrangement = Arrangement.Center,
    ) {
        Text("Set up your profile", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(8.dp))
        Text("People can find you by your username.")
        Spacer(Modifier.height(20.dp))
        OutlinedTextField(
            value = displayName,
            onValueChange = { displayName = it },
            modifier = Modifier.fillMaxWidth(),
            label = { Text("Display name") },
            singleLine = true,
        )
        Spacer(Modifier.height(12.dp))
        OutlinedTextField(
            value = username,
            onValueChange = { username = it.lowercase().filter { char -> char.isLetterOrDigit() || char == '_' } },
            modifier = Modifier.fillMaxWidth(),
            label = { Text("Username") },
            prefix = { Text("@") },
            singleLine = true,
        )
        if (error != null) {
            Spacer(Modifier.height(8.dp))
            Text(error!!, color = MaterialTheme.colorScheme.error)
        }
        Spacer(Modifier.height(18.dp))
        Button(
            onClick = {
                saving = true
                error = null
                repository.saveProfile(user.uid, username, displayName.trim()) { result ->
                    saving = false
                    result.onSuccess(onSaved).onFailure {
                        error = it.localizedMessage ?: "Unable to save profile."
                    }
                }
            },
            modifier = Modifier.fillMaxWidth(),
            enabled = !saving && username.length >= 3 && displayName.trim().length >= 2,
        ) {
            if (saving) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
            else Text("Continue")
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ConversationListScreen(
    user: FirebaseUser,
    profile: ChatProfile,
    repository: ChatRepository,
    onOpen: (ChatConversation) -> Unit,
    onNew: () -> Unit,
    onSignOut: () -> Unit,
) {
    var conversations by remember { mutableStateOf<List<ChatConversation>>(emptyList()) }
    var error by remember { mutableStateOf<String?>(null) }
    var loading by remember { mutableStateOf(true) }

    DisposableEffect(user.uid) {
        val listener = repository.observeConversations(user.uid) { result ->
            result.onSuccess {
                conversations = it
                loading = false
                error = null
            }.onFailure {
                loading = false
                error = it.localizedMessage ?: "Unable to load chats."
            }
        }
        onDispose { listener.remove() }
    }

    Scaffold(
        contentWindowInsets = WindowInsets(0),
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text("K-Chat", fontWeight = FontWeight.Bold)
                        Text("@${profile.username}", style = MaterialTheme.typography.labelSmall)
                    }
                },
                actions = {
                    IconButton(onClick = onNew) { Icon(Icons.Filled.Add, contentDescription = "New chat") }
                    IconButton(onClick = onSignOut) { Icon(Icons.Filled.Logout, contentDescription = "Sign out") }
                },
            )
        },
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            Text(
                "Private conversations",
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 12.dp),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
            )
            when {
                loading -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator()
                }
                error != null -> Text(
                    error!!,
                    modifier = Modifier.padding(20.dp),
                    color = MaterialTheme.colorScheme.error,
                )
                conversations.isEmpty() -> EmptyConversations(onNew)
                else -> LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = androidx.compose.foundation.layout.PaddingValues(bottom = 24.dp),
                ) {
                    items(conversations, key = { it.id }) { conversation ->
                        ConversationRow(conversation, onClick = { onOpen(conversation) })
                    }
                }
            }
        }
    }
}

@Composable
private fun EmptyConversations(onNew: () -> Unit) {
    Column(
        modifier = Modifier.fillMaxSize().padding(28.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Icon(Icons.Filled.Chat, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(40.dp))
        Spacer(Modifier.height(12.dp))
        Text("Your conversations start here", fontWeight = FontWeight.SemiBold)
        Spacer(Modifier.height(6.dp))
        Text("Start a private chat or create a group.", color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.height(18.dp))
        Button(onClick = onNew) { Text("New conversation") }
    }
}

@Composable
private fun ConversationRow(conversation: ChatConversation, onClick: () -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 18.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier.size(48.dp).background(MaterialTheme.colorScheme.primaryContainer, CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                if (conversation.kind == "group") Icons.Filled.Group else Icons.Filled.Chat,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onPrimaryContainer,
            )
        }
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(conversation.title, fontWeight = FontWeight.SemiBold)
            Text(
                conversation.lastMessageText ?: if (conversation.kind == "group") "Group conversation" else "Private conversation",
                maxLines = 1,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.bodyMedium,
            )
        }
    }
}

@Composable
private fun NewConversationDialog(
    user: FirebaseUser,
    profile: ChatProfile,
    repository: ChatRepository,
    onDismiss: () -> Unit,
    onCreated: (ChatConversation) -> Unit,
) {
    var groupMode by remember { mutableStateOf(false) }
    var name by remember { mutableStateOf("") }
    var usernames by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    var creating by remember { mutableStateOf(false) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (groupMode) "Create a group" else "Start a private chat") },
        text = {
            Column {
                if (!groupMode) {
                    OutlinedTextField(
                        value = usernames,
                        onValueChange = { usernames = it },
                        label = { Text("Username") },
                        prefix = { Text("@") },
                        singleLine = true,
                    )
                } else {
                    OutlinedTextField(value = name, onValueChange = { name = it }, label = { Text("Group name") }, singleLine = true)
                    Spacer(Modifier.height(10.dp))
                    OutlinedTextField(
                        value = usernames,
                        onValueChange = { usernames = it },
                        label = { Text("Member usernames, comma-separated") },
                    )
                }
                if (error != null) {
                    Spacer(Modifier.height(8.dp))
                    Text(error!!, color = MaterialTheme.colorScheme.error)
                }
                TextButton(onClick = {
                    groupMode = !groupMode
                    error = null
                }) {
                    Text(if (groupMode) "Create a private chat instead" else "Create a group instead")
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = !creating,
                onClick = {
                    creating = true
                    error = null
                    val callback: (Result<ChatConversation>) -> Unit = { result ->
                        creating = false
                        result.onSuccess(onCreated).onFailure {
                            error = it.localizedMessage ?: "Could not create conversation."
                        }
                    }
                    if (groupMode) {
                        val names = usernames.split(",").map { it.trim().removePrefix("@").lowercase() }.filter { it.isNotBlank() }
                        repository.createGroupConversation(user.uid, profile, name.trim(), names, callback)
                    } else {
                        repository.createDirectConversation(user.uid, profile, usernames.trim().removePrefix("@").lowercase(), callback)
                    }
                },
            ) {
                if (creating) CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                else Text(if (groupMode) "Create" else "Open chat")
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ChatRoomScreen(
    conversation: ChatConversation,
    currentUser: FirebaseUser,
    profile: ChatProfile,
    repository: ChatRepository,
    onBack: () -> Unit,
    onStartCall: (String, String, Boolean) -> Unit,
) {
    var messages by remember(conversation.id) { mutableStateOf<List<ChatMessage>>(emptyList()) }
    var text by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    var sending by remember { mutableStateOf(false) }
    val listState = rememberLazyListState()

    fun inviteCall(audioOnly: Boolean) {
        val room = "KChat-${UUID.randomUUID().toString().replace("-", "")}"
        repository.sendCallInvite(
            conversation.id,
            currentUser.uid,
            profile.displayName,
            room,
            audioOnly,
        ) { result ->
            result.onSuccess { onStartCall(room, profile.displayName, audioOnly) }
                .onFailure { error = it.localizedMessage ?: "Unable to start call." }
        }
    }

    DisposableEffect(conversation.id) {
        val listener = repository.observeMessages(conversation.id) { result ->
            result.onSuccess {
                messages = it
                error = null
            }.onFailure {
                error = it.localizedMessage ?: "Unable to load messages."
            }
        }
        onDispose { listener.remove() }
    }

    LaunchedEffect(messages.size) {
        if (messages.isNotEmpty()) listState.animateScrollToItem(messages.lastIndex)
    }

    Scaffold(
        contentWindowInsets = WindowInsets(0),
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text(conversation.title, fontWeight = FontWeight.SemiBold)
                        Text(
                            if (conversation.kind == "group") "${conversation.memberIds.size} members" else "Private chat",
                            style = MaterialTheme.typography.labelSmall,
                        )
                    }
                },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
                actions = {
                    IconButton(onClick = { inviteCall(true) }) {
                        Icon(Icons.Filled.Call, contentDescription = "Start audio call")
                    }
                    IconButton(onClick = { inviteCall(false) }) {
                        Icon(Icons.Filled.VideoCall, contentDescription = "Start video call")
                    }
                },
            )
        },
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding).imePadding()) {
            if (messages.isEmpty() && error == null) {
                Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                    Text("Send the first message.", color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            } else {
                LazyColumn(
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                    state = listState,
                    contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 14.dp, vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    items(messages, key = { it.id }) { message ->
                        MessageBubble(
                            message = message,
                            isMine = message.senderId == currentUser.uid,
                            onJoinCall = { room, audioOnly -> onStartCall(room, profile.displayName, audioOnly) },
                        )
                    }
                }
            }
            if (error != null) {
                Text(error!!, modifier = Modifier.padding(horizontal = 16.dp), color = MaterialTheme.colorScheme.error)
            }
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                OutlinedTextField(
                    value = text,
                    onValueChange = { text = it.take(4000) },
                    modifier = Modifier.weight(1f),
                    placeholder = { Text("Message") },
                    maxLines = 4,
                )
                Spacer(Modifier.width(8.dp))
                IconButton(
                    enabled = text.isNotBlank() && !sending,
                    onClick = {
                        val messageText = text.trim()
                        if (messageText.isNotEmpty()) {
                            sending = true
                            repository.sendTextMessage(
                                conversation.id,
                                currentUser.uid,
                                profile.displayName,
                                messageText,
                            ) { result ->
                                sending = false
                                result.onSuccess { text = "" }
                                    .onFailure { error = it.localizedMessage ?: "Message not sent." }
                            }
                        }
                    },
                ) {
                    Icon(Icons.AutoMirrored.Filled.Send, contentDescription = "Send message")
                }
            }
        }
    }
}

@Composable
private fun MessageBubble(message: ChatMessage, isMine: Boolean, onJoinCall: (String, Boolean) -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = if (isMine) Arrangement.End else Arrangement.Start,
    ) {
        Card(
            modifier = Modifier.fillMaxWidth(0.84f),
            shape = RoundedCornerShape(18.dp),
            colors = CardDefaults.cardColors(
                containerColor = if (isMine) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant,
            ),
        ) {
            Column(Modifier.padding(horizontal = 14.dp, vertical = 10.dp)) {
                if (!isMine) {
                    Text(message.senderName, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
                    Spacer(Modifier.height(3.dp))
                }
                if (message.kind == "call" && message.roomName != null) {
                    val audioOnly = message.body.startsWith("Audio", ignoreCase = true)
                    Text(if (audioOnly) "Audio call invitation" else "Video call invitation")
                    TextButton(onClick = { onJoinCall(message.roomName, audioOnly) }) {
                        Text(if (audioOnly) "Join audio call" else "Join video call")
                    }
                } else {
                    Text(message.body, color = MaterialTheme.colorScheme.onSurface)
                }
            }
        }
    }
}
