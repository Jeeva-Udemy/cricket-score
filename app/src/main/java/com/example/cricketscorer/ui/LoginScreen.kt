package com.example.cricketscorer.ui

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
import androidx.compose.material3.Button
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
    var form by remember { mutableStateOf(viewModel.savedProfile) }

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
            "Log in with your details. Your team's matches and squads appear once you're in.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = androidx.compose.ui.text.style.TextAlign.Center
        )
        Spacer(Modifier.height(8.dp))
        UserDetailsForm(form = form, onChange = { form = it })
        Button(
            onClick = { viewModel.login(form.name, form.mobile, form.email, onLoggedIn) },
            enabled = !working && userDetailsValid(form),
            modifier = Modifier.fillMaxWidth()
        ) {
            Text(if (working) "Logging in…" else "Log in")
        }
    }
}

internal fun userDetailsValid(p: UserProfileStore.Profile): Boolean =
    p.name.isNotBlank() && UserProfileStore.isValidMobile(p.mobile) && UserProfileStore.isValidEmail(p.email)

/** Name / mobile / email, all mandatory — on the login page and in "Edit profile". */
@Composable
internal fun UserDetailsForm(form: UserProfileStore.Profile, onChange: (UserProfileStore.Profile) -> Unit) {
    val mobileWrong = form.mobile.isNotBlank() && !UserProfileStore.isValidMobile(form.mobile)
    val emailWrong = form.email.isNotBlank() && !UserProfileStore.isValidEmail(form.email)
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedTextField(
            value = form.name,
            onValueChange = { onChange(form.copy(name = capitalizeFirstLetter(it))) },
            label = { Text("Your name *") },
            singleLine = true,
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Words),
            modifier = Modifier.fillMaxWidth()
        )
        OutlinedTextField(
            value = form.mobile,
            onValueChange = { onChange(form.copy(mobile = it)) },
            label = { Text("Mobile number *") },
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone),
            isError = mobileWrong,
            modifier = Modifier.fillMaxWidth()
        )
        if (mobileWrong) FormHint("Enter a 10-digit mobile number.")
        OutlinedTextField(
            value = form.email,
            onValueChange = { onChange(form.copy(email = it.trim())) },
            label = { Text("Gmail / email *") },
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email),
            isError = emailWrong,
            modifier = Modifier.fillMaxWidth()
        )
        if (emailWrong) FormHint("Enter a full email address, like name@gmail.com.")
        Text(
            "Use the Google account on this phone — new versions of the app are sent to it.",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

@Composable
private fun FormHint(text: String) {
    Text(text, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.error)
}
