package com.example.cricketscorer.ui

import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.OutlinedButton
import androidx.compose.foundation.text.KeyboardActions
import androidx.activity.compose.BackHandler
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.SportsCricket
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.example.cricketscorer.data.UserProfileStore
import com.example.cricketscorer.viewmodel.LoginViewModel

/** First screen until the phone is logged in. There is no way past it without all details. */
@Composable
fun LoginScreen(viewModel: LoginViewModel, onLoggedIn: () -> Unit) {
    val working by viewModel.working.collectAsState()
    val existingUser by viewModel.existingUser.collectAsState()
    val problem by viewModel.problem.collectAsState()
    val emailMissing by viewModel.emailMissing.collectAsState()
    var form by remember { mutableStateOf(viewModel.savedProfile) }
    BackHandler(enabled = existingUser && !working) { viewModel.showExistingUser(false) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .imePadding()
            .padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Spacer(Modifier.height(32.dp))
        Icon(
            Icons.Default.SportsCricket,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier.size(56.dp)
        )
        Text("Welcome to Wickt", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
        Text(
            "Your mobile number links this phone to your team. Its matches and teams appear once you're in.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = androidx.compose.ui.text.style.TextAlign.Center
        )
        Spacer(Modifier.height(8.dp))
        if (existingUser) {
            val valid = UserProfileStore.isValidMobile(form.mobile) && (!emailMissing || UserProfileStore.isValidEmail(form.email))
            fun logIn() { if (valid && !working) viewModel.loginExisting(form.mobile, form.email, onLoggedIn) }
            MobileField(
                form.mobile, { form = form.copy(mobile = it); viewModel.mobileChanged() },
                hint = "The number you logged in with before", last = !emailMissing, onDone = ::logIn
            )
            if (emailMissing) EmailField(
                form.email, { form = form.copy(email = it) },
                hint = "We found you, but not your email yet. Enter it once and it is kept with your number.", onDone = ::logIn
            )
            problem?.let { ErrorText(it, Modifier.fillMaxWidth()) }
            WideButton(if (working) "Checking…" else "Log in", enabled = !working && valid, onClick = ::logIn)
            OutlinedButton(
                onClick = { viewModel.showExistingUser(false) }, enabled = !working, shape = MaterialTheme.shapes.medium,
                modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp)
            ) { Text("New User") }
        } else {
            UserDetailsForm(form = form, onChange = { form = it })
            WideButton(
                if (working) "Logging in…" else "Log in",
                enabled = !working && userDetailsValid(form),
                onClick = { viewModel.login(form.name, form.mobile, form.email, onLoggedIn) }
            )
            OutlinedButton(
                onClick = { viewModel.showExistingUser(true) }, enabled = !working, shape = MaterialTheme.shapes.medium,
                modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp)
            ) { Text("Existing User") }
        }
    }
}

/** [emailNeeded] = false for someone who logged in with only their number and has no email here. */
internal fun userDetailsValid(p: UserProfileStore.Profile, emailNeeded: Boolean = true): Boolean =
    p.name.isNotBlank() && UserProfileStore.isValidMobile(p.mobile) &&
        (UserProfileStore.isValidEmail(p.email) || (!emailNeeded && p.email.isBlank()))

@Composable
private fun MobileField(value: String, onChange: (String) -> Unit, hint: String, last: Boolean = false, onDone: () -> Unit = {}) {
    val wrong = value.isNotBlank() && !UserProfileStore.isValidMobile(value)
    OutlinedTextField(
        value = value,
        onValueChange = onChange,
        label = { Text("Mobile number") },
        prefix = { Text("+91 ") },
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone, imeAction = if (last) ImeAction.Done else ImeAction.Next),
        keyboardActions = if (last) KeyboardActions(onDone = { onDone() }) else KeyboardActions(),
        isError = wrong,
        supportingText = { Text(if (wrong) "Enter a 10-digit mobile number" else hint) },
        modifier = Modifier.fillMaxWidth()
    )
}

/** Name / mobile / email, all mandatory — on the login page and in "Edit profile". */
@Composable
internal fun UserDetailsForm(form: UserProfileStore.Profile, onChange: (UserProfileStore.Profile) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedTextField(
            value = form.name,
            onValueChange = { onChange(form.copy(name = capitalizeFirstLetter(it))) },
            label = { Text("Your name") },
            singleLine = true,
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Words, imeAction = ImeAction.Next),
            modifier = Modifier.fillMaxWidth()
        )
        MobileField(form.mobile, { onChange(form.copy(mobile = it)) }, hint = "Your team finds you by this number")
        EmailField(form.email, { onChange(form.copy(email = it)) })
    }
}

@Composable
private fun EmailField(
    value: String, onChange: (String) -> Unit,
    hint: String = "New versions of the app are sent here. Use this phone's Google account.", onDone: (() -> Unit)? = null
) {
    val wrong = value.isNotBlank() && !UserProfileStore.isValidEmail(value)
    OutlinedTextField(
        value = value,
        onValueChange = { onChange(it.trim()) },
        label = { Text("Email") },
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email, imeAction = ImeAction.Done),
        keyboardActions = if (onDone != null) KeyboardActions(onDone = { onDone() }) else KeyboardActions(),
        isError = wrong,
        supportingText = { Text(if (wrong) "Enter a full address, like name@gmail.com" else hint) },
        modifier = Modifier.fillMaxWidth()
    )
}
