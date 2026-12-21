package com.chritter.healthvitals.ui

import androidx.annotation.DrawableRes
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ZoomIn
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.chritter.healthvitals.R

private data class DeveloperPhoto(
    @DrawableRes val resId: Int,
    val label: String
)

@Composable
fun AboutDeveloperScreen(
    onBackClick: () -> Unit
) {
    val scrollState = rememberScrollState()
    var selectedPhoto by remember { mutableStateOf<DeveloperPhoto?>(null) }

    val photos = remember {
        listOf(
            DeveloperPhoto(R.drawable.zelda_photo, "Zelda"),
            DeveloperPhoto(R.drawable.aquarium_photo, "75-Gallon Planted Tank")
        )
    }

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
            IconButton(
                onClick = onBackClick,
                modifier = Modifier.size(40.dp)
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                    contentDescription = "Back",
                    tint = Palette.TextPrimary
                )
            }
            Spacer(modifier = Modifier.width(4.dp))
            Text(
                text = "About the Developer",
                color = Palette.TextPrimary,
                fontSize = 22.sp,
                fontWeight = FontWeight.Bold
            )
        }

        // ---- SCROLLABLE CONTENT ----------------------------------------------
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(scrollState)
                .padding(
                    start = 16.dp,
                    end = 16.dp,
                    top = 8.dp,
                    bottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding() + 24.dp
                ),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            // ---- HEADER CARD -------------------------------------------------
            DeveloperCard {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = "About the Developer",
                        color = Palette.TextPrimary,
                        fontSize = 18.sp,
                        fontWeight = FontWeight.Bold
                    )
                    SettingsStatusPillBadge(text = "Version 1.0", isOk = true)
                }

                Spacer(modifier = Modifier.height(10.dp))

                Text(
                    text = "You actually did it. You built the app to Version 1.0—good on you.",
                    color = MaterialTheme.colorScheme.primary,
                    fontSize = 14.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    lineHeight = 20.sp
                )
            }

            // ---- CARD 1: WHO IS CHRITTER? + PHOTO SHOWCASE -------------------
            DeveloperStoryCard(
                title = "Who is Chritter?",
                body = "If you’re reading this and you’re not Chritter, you might be a little confused. Let me tell you a bit about myself.\n\n" +
                    "My name is Christopher, though I go by Chritter online. I have a pretty wide range of hobbies. I’ve been a car guy since my teens, so you can usually find me driving my Fiesta ST around Oklahoma City. When I'm not out on the streets, I’m a big introvert who loves hanging out with my dog, Zelda (who refused to stop pestering me the entire time I was building this), tinkering with my PC, and taking care of my planted 75-gallon aquarium. I’ve built four Hackintoshes and spun up countless Docker containers—ask me about my Jellyfin server sometime."
            ) {
                Spacer(modifier = Modifier.height(14.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    photos.forEach { photo ->
                        PhotoShowcaseTile(
                            photo = photo,
                            modifier = Modifier.weight(1f),
                            onClick = { selectedPhoto = photo }
                        )
                    }
                }
            }

            // ---- CARD 2: WHY I BUILT THIS ------------------------------------
            DeveloperStoryCard(
                title = "Why I Built This",
                body = "I originally started Chritters Health Vitals purely for the widgets, but it slowly grew into a full-blown replacement for Samsung Health. Samsung nailed the design early on, only to ruin it with bloat—unwanted AI features, workout coaching, and \"Together\" (whatever that is). They leaned hard into enshittification, and I figured I could do better.\n\n" +
                    "Of course, I didn't get here alone. A huge thank-you goes to my girlfriend, Mel, who has been my biggest supporter through all of this. Even though I constantly pestered her for feedback (and probably annoyed her with it), her suggestions shaped a ton of what you see here—she’s the reason the app is organized into clean tabs like Overview, Glucose, Vitals, and AI Insights. She also hooked me up with Google AI Pro so I wouldn't keep slamming into usage limits every five minutes like I did when I first started."
            )

            // ---- CARD 3: BUILT WITH AI, ZERO SYNTAX --------------------------
            DeveloperStoryCard(
                title = "Built With AI, Zero Syntax",
                body = "We live in a wild new world where a guy with an imagination, too much free time, and a stubborn streak can throw way too many prompts at Gemini and Claude—wasting \"God knows how much water\" cooling data centers, as Mel (an environmental major who actually knows the numbers) loves to remind me—to build something I could have only dreamed about a few years ago. I don't know a single line of coding syntax, yet I built a working app with AI. My very first app, mind you. Who knows where this takes me in five or ten years?\n\n" +
                    "I know this version is tailored pretty specifically to my own setup, so if you aren't Chritter, thank you from the bottom of my heart for using my app anyway. It genuinely means a lot to me. :)\n\n" +
                    "Now I'll shut up and get back to work—I promise to make Version 2.0 geared toward everyone, diabetic or not, Samsung Watch user or not."
            )
        }
    }

    selectedPhoto?.let { photo ->
        FullscreenPhotoViewerDialog(
            photo = photo,
            onDismiss = { selectedPhoto = null }
        )
    }
}

@Composable
private fun DeveloperCard(
    content: @Composable () -> Unit
) {
    Card(
        colors = CardDefaults.cardColors(containerColor = Palette.Card),
        shape = RoundedCornerShape(22.dp),
        border = BorderStroke(1.dp, Palette.CardBorder),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(18.dp)) {
            content()
        }
    }
}

@Composable
private fun DeveloperStoryCard(
    title: String,
    body: String,
    extraContent: @Composable (() -> Unit)? = null
) {
    DeveloperCard {
        Text(
            text = title,
            color = MaterialTheme.colorScheme.primary,
            fontSize = 15.5.sp,
            fontWeight = FontWeight.Bold,
            letterSpacing = 0.2.sp
        )
        Spacer(modifier = Modifier.height(10.dp))
        Text(
            text = body,
            color = Palette.TextPrimary,
            fontSize = 14.sp,
            lineHeight = 21.sp
        )
        extraContent?.invoke()
    }
}

@Composable
private fun PhotoShowcaseTile(
    photo: DeveloperPhoto,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(14.dp))
            .background(Palette.InputBg)
            .border(1.dp, Palette.CardBorder, RoundedCornerShape(14.dp))
            .clickable(onClick = onClick)
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(1.1f)
        ) {
            Image(
                painter = painterResource(id = photo.resId),
                contentDescription = photo.label,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize()
            )
            Box(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(8.dp)
                    .size(26.dp)
                    .clip(CircleShape)
                    .background(Color.Black.copy(alpha = 0.6f)),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Rounded.ZoomIn,
                    contentDescription = "Zoom ${photo.label}",
                    tint = Color.White,
                    modifier = Modifier.size(16.dp)
                )
            }
        }

        Text(
            text = photo.label,
            color = Palette.TextSecondary,
            fontSize = 12.sp,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 8.dp),
            textAlign = TextAlign.Center
        )
    }
}

@Composable
private fun FullscreenPhotoViewerDialog(
    photo: DeveloperPhoto,
    onDismiss: () -> Unit
) {
    var scale by remember(photo) { mutableFloatStateOf(1f) }
    var offset by remember(photo) { mutableStateOf(Offset.Zero) }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = 0.96f))
        ) {
            Image(
                painter = painterResource(id = photo.resId),
                contentDescription = photo.label,
                contentScale = ContentScale.Fit,
                modifier = Modifier
                    .fillMaxSize()
                    .pointerInput(photo) {
                        detectTapGestures(
                            onDoubleTap = {
                                if (scale > 1f) {
                                    scale = 1f
                                    offset = Offset.Zero
                                } else {
                                    scale = 2.5f
                                }
                            }
                        )
                    }
                    .pointerInput(photo) {
                        detectTransformGestures { _, pan, zoom, _ ->
                            val newScale = (scale * zoom).coerceIn(1f, 5f)
                            scale = newScale
                            offset = if (newScale > 1f) {
                                offset + pan
                            } else {
                                Offset.Zero
                            }
                        }
                    }
                    .graphicsLayer(
                        scaleX = scale,
                        scaleY = scale,
                        translationX = offset.x,
                        translationY = offset.y
                    )
            )

            IconButton(
                onClick = onDismiss,
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .statusBarsPadding()
                    .padding(16.dp)
                    .size(40.dp)
                    .clip(CircleShape)
                    .background(Color.Black.copy(alpha = 0.6f))
            ) {
                Icon(
                    imageVector = Icons.Rounded.Close,
                    contentDescription = "Close",
                    tint = Color.White
                )
            }

            Box(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .background(Color.Black.copy(alpha = 0.6f))
                    .navigationBarsPadding()
                    .padding(horizontal = 20.dp, vertical = 14.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = photo.label,
                    color = Color.White,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold,
                    textAlign = TextAlign.Center
                )
            }
        }
    }
}
