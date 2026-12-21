package com.chritter.healthvitals.ui

import android.app.DatePickerDialog
import android.app.TimePickerDialog
import android.content.Context
import android.content.ContextWrapper
import android.util.Log
import androidx.activity.ComponentActivity
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.CalendarToday
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.EditCalendar
import androidx.compose.material.icons.rounded.LocalHospital
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material.icons.rounded.SmokingRooms
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.chritter.healthvitals.data.SubstanceFrequency
import com.chritter.healthvitals.data.UserProfile
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

private fun Context.findActivity(): ComponentActivity? {
    var ctx = this
    while (ctx is ContextWrapper) {
        if (ctx is ComponentActivity) return ctx
        ctx = ctx.baseContext
    }
    return null
}

private fun formatTimeMinutes(minutes: Int): String {
    val hrs = (minutes / 60) % 24
    val mins = minutes % 60
    val ampm = if (hrs >= 12) "PM" else "AM"
    val displayHr = when (hrs % 12) {
        0 -> 12
        else -> hrs % 12
    }
    return String.format(Locale.US, "%d:%02d %s", displayHr, mins, ampm)
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun PersonalProfileScreen(
    onBackClick: () -> Unit,
    viewModel: PersonalProfileViewModel = viewModel()
) {
    val context = LocalContext.current
    val profile by viewModel.userProfile.collectAsState()

    fun updateProfile(newProfile: UserProfile) {
        viewModel.updateProfile(newProfile)
    }

    val scrollState = rememberScrollState()

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Palette.BgOuter)
            .statusBarsPadding()
    ) {
        // ---- TOP BAR ---------------------------------------------------------
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = onBackClick) {
                Icon(
                    imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                    contentDescription = "Back",
                    tint = Palette.TextPrimary
                )
            }
            Spacer(modifier = Modifier.width(8.dp))
            Column {
                Text(
                    text = "Personal Profile & AI Context",
                    color = Palette.TextPrimary,
                    fontSize = 20.sp,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    text = "Demographics, schedule & vices for Gemma 3 1B AI Coach",
                    color = Palette.TextSecondary,
                    fontSize = 12.sp
                )
            }
        }

        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(scrollState)
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {

            // ---- SECTION 1: BIRTH DATE & AGE --------------------------------
            ProfileSectionCard(
                title = "Birth Date & Age",
                icon = Icons.Rounded.CalendarToday
            ) {
                val ageYears = profile.calculateAgeYears()
                val formattedDob = profile.birthDateMs?.takeIf { it > 0L }?.let { ms ->
                    try {
                        SimpleDateFormat("MMM d, yyyy", Locale.US).format(Date(ms))
                    } catch (_: Exception) {
                        "Not set"
                    }
                } ?: "Not set"

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Date of Birth: $formattedDob",
                            color = Palette.TextPrimary,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Medium
                        )
                        Text(
                            text = if (ageYears != null) "Calculated Age: $ageYears years old" else "Age auto-calculated from birth date",
                            color = if (ageYears != null) Palette.Green else Palette.TextSecondary,
                            fontSize = 13.sp,
                            fontWeight = if (ageYears != null) FontWeight.SemiBold else FontWeight.Normal
                        )
                    }

                    OutlinedButton(
                        onClick = {
                            val activity = context.findActivity()
                            val dlgContext = activity ?: context
                            val calendar = Calendar.getInstance()
                            profile.birthDateMs?.takeIf { it > 0L }?.let { calendar.timeInMillis = it }
                            try {
                                val datePicker = DatePickerDialog(
                                    dlgContext,
                                    { _, year, month, dayOfMonth ->
                                        val selCal = Calendar.getInstance()
                                        selCal.set(year, month, dayOfMonth, 12, 0, 0)
                                        updateProfile(profile.copy(birthDateMs = selCal.timeInMillis))
                                    },
                                    calendar.get(Calendar.YEAR),
                                    calendar.get(Calendar.MONTH),
                                    calendar.get(Calendar.DAY_OF_MONTH)
                                )
                                datePicker.show()
                            } catch (e: Exception) {
                                Log.e("PersonalProfileScreen", "Failed to show DatePickerDialog", e)
                            }
                        },
                        colors = ButtonDefaults.outlinedButtonColors(
                            contentColor = Palette.Green
                        ),
                        border = BorderStroke(1.dp, Palette.Green.copy(alpha = 0.5f))
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.EditCalendar,
                            contentDescription = null,
                            modifier = Modifier.padding(end = 6.dp)
                        )
                        val currentBirthMs = profile.birthDateMs
                        Text(
                            text = if (currentBirthMs == null || currentBirthMs <= 0L) "Select Date" else "Change",
                            maxLines = 1,
                            softWrap = false
                        )
                    }
                }
            }

            // ---- SECTION 2: MEDICAL CONDITIONS & CLINICAL NOTES --------------
            ProfileSectionCard(
                title = "Medical Conditions & Clinical Notes",
                icon = Icons.Rounded.LocalHospital
            ) {
                Text(
                    text = "Select applicable conditions or add custom notes:",
                    color = Palette.TextSecondary,
                    fontSize = 13.sp
                )

                Spacer(modifier = Modifier.height(8.dp))

                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    UserProfile.PRESET_CONDITIONS.forEach { condition ->
                        val selected = profile.medicalConditions.contains(condition)
                        FilterChip(
                            selected = selected,
                            onClick = {
                                val newConditions = profile.medicalConditions.toMutableSet()
                                if (selected) {
                                    newConditions.remove(condition)
                                } else {
                                    newConditions.add(condition)
                                }
                                updateProfile(profile.copy(medicalConditions = newConditions))
                            },
                            label = { Text(condition) },
                            leadingIcon = if (selected) {
                                {
                                    Icon(
                                        imageVector = Icons.Rounded.Check,
                                        contentDescription = null,
                                        modifier = Modifier.padding(end = 2.dp)
                                    )
                                }
                            } else null,
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = Palette.Green.copy(alpha = 0.2f),
                                selectedLabelColor = Palette.Green,
                                selectedLeadingIconColor = Palette.Green,
                                containerColor = Palette.InputBg,
                                labelColor = Palette.TextSecondary
                            ),
                            border = FilterChipDefaults.filterChipBorder(
                                enabled = true,
                                selected = selected,
                                selectedBorderColor = Palette.Green,
                                borderColor = Color.White.copy(alpha = 0.15f)
                            )
                        )
                    }
                }

                Spacer(modifier = Modifier.height(12.dp))

                OutlinedTextField(
                    value = profile.customConditions,
                    onValueChange = { updateProfile(profile.copy(customConditions = it)) },
                    label = { Text("Other Conditions (comma-separated)") },
                    placeholder = { Text("e.g. Asthma, Chronic Migraines, Sleep Apnea") },
                    modifier = Modifier.fillMaxWidth(),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedTextColor = Palette.TextPrimary,
                        unfocusedTextColor = Palette.TextPrimary,
                        focusedBorderColor = Palette.Green,
                        unfocusedBorderColor = Color.White.copy(alpha = 0.2f),
                        focusedLabelColor = Palette.Green,
                        unfocusedLabelColor = Palette.TextSecondary
                    ),
                    singleLine = true
                )

                Spacer(modifier = Modifier.height(12.dp))

                OutlinedTextField(
                    value = profile.medicationsNotes,
                    onValueChange = { updateProfile(profile.copy(medicationsNotes = it)) },
                    label = { Text("Medications & Clinical Notes") },
                    placeholder = { Text("e.g. Metformin 500mg daily, night-shift fatigue") },
                    modifier = Modifier.fillMaxWidth(),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedTextColor = Palette.TextPrimary,
                        unfocusedTextColor = Palette.TextPrimary,
                        focusedBorderColor = Palette.Green,
                        unfocusedBorderColor = Color.White.copy(alpha = 0.2f),
                        focusedLabelColor = Palette.Green,
                        unfocusedLabelColor = Palette.TextSecondary
                    ),
                    maxLines = 3
                )
            }

            // ---- SECTION 3: WORK SCHEDULE ------------------------------------
            ProfileSectionCard(
                title = "Work Schedule & Shift Rhythm",
                icon = Icons.Rounded.Schedule
            ) {
                val isOnShiftNow = profile.isUserOnShift()
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Scheduled Work Days:",
                        color = Palette.TextSecondary,
                        fontSize = 13.sp
                    )
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = if (isOnShiftNow) Palette.Green.copy(alpha = 0.2f) else Color.White.copy(alpha = 0.08f),
                        border = BorderStroke(
                            1.dp,
                            if (isOnShiftNow) Palette.Green else Color.White.copy(alpha = 0.2f)
                        )
                    ) {
                        Text(
                            text = if (isOnShiftNow) "Currently On Shift" else "Currently Off Work",
                            color = if (isOnShiftNow) Palette.Green else Palette.TextSecondary,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                        )
                    }
                }

                Spacer(modifier = Modifier.height(8.dp))

                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    UserProfile.DAYS_OF_WEEK.forEach { (dayInt, label) ->
                        val selected = profile.workDays.contains(dayInt)
                        FilterChip(
                            selected = selected,
                            onClick = {
                                val newDays = profile.workDays.toMutableSet()
                                if (selected) {
                                    newDays.remove(dayInt)
                                } else {
                                    newDays.add(dayInt)
                                }
                                updateProfile(profile.copy(workDays = newDays))
                            },
                            label = {
                                Text(
                                    text = label,
                                    fontSize = 11.sp,
                                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                                    maxLines = 1,
                                    softWrap = false
                                )
                            },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = Palette.Green.copy(alpha = 0.25f),
                                selectedLabelColor = Palette.Green,
                                containerColor = Palette.InputBg,
                                labelColor = Palette.TextSecondary
                            ),
                            border = FilterChipDefaults.filterChipBorder(
                                enabled = true,
                                selected = selected,
                                selectedBorderColor = Palette.Green,
                                borderColor = Color.White.copy(alpha = 0.15f)
                            )
                        )
                    }
                }

                Spacer(modifier = Modifier.height(12.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column {
                        Text(
                            text = "Shift Start Time",
                            color = Palette.TextSecondary,
                            fontSize = 12.sp
                        )
                        Text(
                            text = formatTimeMinutes(profile.shiftStartMinutes),
                            color = Palette.TextPrimary,
                            fontSize = 16.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    }

                    OutlinedButton(
                        onClick = {
                            val activity = context.findActivity()
                            val dlgContext = activity ?: context
                            val startHrs = (profile.shiftStartMinutes / 60).coerceIn(0, 23)
                            val startMins = (profile.shiftStartMinutes % 60).coerceIn(0, 59)
                            try {
                                TimePickerDialog(
                                    dlgContext,
                                    { _, hour, minute ->
                                        updateProfile(profile.copy(shiftStartMinutes = hour * 60 + minute))
                                    },
                                    startHrs,
                                    startMins,
                                    false
                                ).show()
                            } catch (e: Exception) {
                                Log.e("PersonalProfileScreen", "Failed to show TimePickerDialog for start time", e)
                            }
                        },
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = Palette.Green),
                        border = BorderStroke(1.dp, Palette.Green.copy(alpha = 0.5f))
                    ) {
                        Text("Set Start")
                    }
                }

                Spacer(modifier = Modifier.height(8.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column {
                        Text(
                            text = "Shift End Time",
                            color = Palette.TextSecondary,
                            fontSize = 12.sp
                        )
                        Text(
                            text = formatTimeMinutes(profile.shiftEndMinutes),
                            color = Palette.TextPrimary,
                            fontSize = 16.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    }

                    OutlinedButton(
                        onClick = {
                            val activity = context.findActivity()
                            val dlgContext = activity ?: context
                            val endHrs = (profile.shiftEndMinutes / 60).coerceIn(0, 23)
                            val endMins = (profile.shiftEndMinutes % 60).coerceIn(0, 59)
                            try {
                                TimePickerDialog(
                                    dlgContext,
                                    { _, hour, minute ->
                                        updateProfile(profile.copy(shiftEndMinutes = hour * 60 + minute))
                                    },
                                    endHrs,
                                    endMins,
                                    false
                                ).show()
                            } catch (e: Exception) {
                                Log.e("PersonalProfileScreen", "Failed to show TimePickerDialog for end time", e)
                            }
                        },
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = Palette.Green),
                        border = BorderStroke(1.dp, Palette.Green.copy(alpha = 0.5f))
                    ) {
                        Text("Set End")
                    }
                }
            }

            // ---- SECTION 4: SUBSTANCES / VICES -------------------------------
            ProfileSectionCard(
                title = "Substances & Vices",
                icon = Icons.Rounded.SmokingRooms
            ) {
                Text(
                    text = "Frequency of use & 24h recent use status:",
                    color = Palette.TextSecondary,
                    fontSize = 13.sp
                )

                Spacer(modifier = Modifier.height(8.dp))

                // Nicotine
                SubstanceFrequencyRow(
                    title = "Nicotine",
                    frequency = profile.nicotineFrequency,
                    used24h = profile.nicotineUsed24h,
                    onFrequencyChange = { updateProfile(profile.copy(nicotineFrequency = it)) },
                    onUsed24hChange = { updateProfile(profile.copy(nicotineUsed24h = it)) }
                )

                Spacer(modifier = Modifier.height(12.dp))

                // Cannabis
                SubstanceFrequencyRow(
                    title = "Cannabis",
                    frequency = profile.cannabisFrequency,
                    used24h = profile.cannabisUsed24h,
                    onFrequencyChange = { updateProfile(profile.copy(cannabisFrequency = it)) },
                    onUsed24hChange = { updateProfile(profile.copy(cannabisUsed24h = it)) }
                )

                Spacer(modifier = Modifier.height(12.dp))

                // Alcohol
                SubstanceFrequencyRow(
                    title = "Alcohol",
                    frequency = profile.alcoholFrequency,
                    used24h = profile.alcoholUsed24h,
                    onFrequencyChange = { updateProfile(profile.copy(alcoholFrequency = it)) },
                    onUsed24hChange = { updateProfile(profile.copy(alcoholUsed24h = it)) }
                )
            }

            Spacer(modifier = Modifier.height(24.dp))
        }
    }
}

@Composable
private fun ProfileSectionCard(
    title: String,
    icon: ImageVector,
    content: @Composable () -> Unit
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = Palette.Card),
        border = BorderStroke(1.dp, Color.White.copy(alpha = 0.08f))
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.padding(bottom = 12.dp)
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = Palette.Green,
                    modifier = Modifier.padding(end = 8.dp)
                )
                Text(
                    text = title,
                    color = Palette.TextPrimary,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Bold
                )
            }
            content()
        }
    }
}

@Composable
private fun SubstanceFrequencyRow(
    title: String,
    frequency: SubstanceFrequency,
    used24h: Boolean,
    onFrequencyChange: (SubstanceFrequency) -> Unit,
    onUsed24hChange: (Boolean) -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(Palette.InputBg, shape = RoundedCornerShape(12.dp))
            .padding(12.dp)
    ) {
        Text(
            text = title,
            color = Palette.TextPrimary,
            fontSize = 14.sp,
            fontWeight = FontWeight.SemiBold
        )

        Spacer(modifier = Modifier.height(8.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            SubstanceFrequency.entries.forEach { freq ->
                val selected = frequency == freq
                FilterChip(
                    selected = selected,
                    onClick = { onFrequencyChange(freq) },
                    modifier = Modifier.weight(1f),
                    label = {
                        Text(
                            text = freq.label,
                            fontSize = 11.sp,
                            fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                            maxLines = 1,
                            softWrap = false,
                            modifier = Modifier.fillMaxWidth(),
                            textAlign = TextAlign.Center
                        )
                    },
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = Palette.Green.copy(alpha = 0.25f),
                        selectedLabelColor = Palette.Green,
                        containerColor = Color.Transparent,
                        labelColor = Palette.TextSecondary
                    ),
                    border = FilterChipDefaults.filterChipBorder(
                        enabled = true,
                        selected = selected,
                        selectedBorderColor = Palette.Green,
                        borderColor = Color.White.copy(alpha = 0.1f)
                    )
                )
            }
        }

        Spacer(modifier = Modifier.height(8.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "Used in last 24h",
                color = Palette.TextSecondary,
                fontSize = 12.sp
            )
            Switch(
                checked = used24h,
                onCheckedChange = onUsed24hChange,
                colors = SwitchDefaults.colors(
                    checkedThumbColor = Palette.Green,
                    checkedTrackColor = Palette.Green.copy(alpha = 0.3f),
                    uncheckedThumbColor = Palette.TextSecondary,
                    uncheckedTrackColor = Palette.InputBg
                )
            )
        }
    }
}
