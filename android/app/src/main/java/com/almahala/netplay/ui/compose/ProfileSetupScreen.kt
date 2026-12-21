package com.almahala.netplay.ui.compose

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AddAPhoto
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.outlined.Badge
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.almahala.netplay.AppSettingsManager
import com.almahala.netplay.UserManager
import com.almahala.netplay.UserProfile
import com.almahala.netplay.network.CloudflareClient
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

@Composable
fun ProfileSetupScreen(
    initialUser: UserProfile? = null,
    onCompleted: (UserProfile?) -> Unit
) {
    val context = LocalContext.current
    val focusManager = LocalFocusManager.current
    val coroutineScope = rememberCoroutineScope()

    val currentUser = remember(initialUser) {
        initialUser ?: UserManager.getCurrentUser(context)
    }

    var displayName by remember {
        mutableStateOf(
            currentUser?.fullName?.takeIf { it.isNotBlank() }
                ?: currentUser?.username?.takeIf { it.isNotBlank() }
                ?: ""
        )
    }
    var selectedAvatarUri by remember { mutableStateOf<Uri?>(null) }
    val existingAvatarUrl = remember(currentUser) { currentUser?.avatar.orEmpty() }
    var isSaving by remember { mutableStateOf(false) }

    val imagePickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.GetContent()
    ) { uri: Uri? ->
        if (uri != null) {
            selectedAvatarUri = uri
        }
    }

    val skipSetup = {
        if (!isSaving) {
            CloudflareClient.markNeedsProfileSetup(context, false)
            onCompleted(currentUser)
        }
    }

    val saveProfile = {
        val trimmedName = displayName.trim()
        if (trimmedName.isEmpty() && selectedAvatarUri == null) {
            Toast.makeText(context, "يرجى كتابة الاسم أو اختيار صورة أو الضغط على تخطي", Toast.LENGTH_SHORT).show()
        } else if (!isSaving) {
            focusManager.clearFocus()
            isSaving = true
            coroutineScope.launch(Dispatchers.IO) {
                var finalAvatarUrl: String = existingAvatarUrl
                val uriToUpload = selectedAvatarUri

                if (uriToUpload != null) {
                    try {
                        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                        context.contentResolver.openInputStream(uriToUpload)?.use {
                            BitmapFactory.decodeStream(it, null, bounds)
                        }
                        var sample = 1
                        while (bounds.outWidth / sample > 800 || bounds.outHeight / sample > 800) {
                            sample *= 2
                        }
                        val opts = BitmapFactory.Options().apply { inSampleSize = sample }
                        val bmp = context.contentResolver.openInputStream(uriToUpload)?.use {
                            BitmapFactory.decodeStream(it, null, opts)
                        }
                        val bytes = if (bmp != null) {
                            val baos = ByteArrayOutputStream()
                            bmp.compress(Bitmap.CompressFormat.JPEG, 82, baos)
                            bmp.recycle()
                            baos.toByteArray()
                        } else {
                            context.contentResolver.openInputStream(uriToUpload)?.use { it.readBytes() }
                        }

                        if (bytes != null && bytes.isNotEmpty()) {
                            val filename = "avatar_${currentUser?.username ?: "user"}_${System.currentTimeMillis()}.jpg"
                            val latch = CountDownLatch(1)
                            CloudflareClient.uploadAvatar(context, bytes, filename) { ok, r2Url ->
                                if (ok && !r2Url.isNullOrBlank()) {
                                    finalAvatarUrl = r2Url
                                }
                                latch.countDown()
                            }
                            latch.await(15, TimeUnit.SECONDS)
                        }
                    } catch (_: Exception) {}
                }

                val effectiveName = trimmedName.ifBlank {
                    currentUser?.fullName?.ifBlank { currentUser.username } ?: ""
                }

                val updateLatch = CountDownLatch(1)
                var updatedProfileResult: UserProfile? = currentUser?.copy(
                    fullName = effectiveName,
                    avatar = finalAvatarUrl
                )
                CloudflareClient.updateMyProfile(
                    context = context,
                    displayName = effectiveName,
                    avatarUrl = finalAvatarUrl.ifBlank { null }
                ) { ok, serverProfile ->
                    if (ok && serverProfile != null) {
                        updatedProfileResult = serverProfile
                    }
                    updateLatch.countDown()
                }
                updateLatch.await(12, TimeUnit.SECONDS)

                withContext(Dispatchers.Main) {
                    AppSettingsManager.setUserName(context, effectiveName)
                    if (finalAvatarUrl.isNotBlank()) {
                        AppSettingsManager.setUserAvatar(context, finalAvatarUrl)
                    }
                    updatedProfileResult?.let { prof ->
                        UserManager.saveCurrentUserProfile(context, prof)
                    }
                    CloudflareClient.markNeedsProfileSetup(context, false)
                    isSaving = false
                    Toast.makeText(context, "تم حفظ ملفك الشخصي بنجاح ✨", Toast.LENGTH_SHORT).show()
                    onCompleted(updatedProfileResult)
                }
            }
        }
    }

    val setupTokens = appTokens()
    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
        BlueGlassWaveBackground(modifier = Modifier.fillMaxSize()) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(if (setupTokens.isBlueGlass) Color.Transparent else Color(0xFFF0F6FF))
                    .statusBarsPadding()
                    .navigationBarsPadding()
            ) {
                if (!setupTokens.isBlueGlass) {
                    Canvas(modifier = Modifier.fillMaxSize()) {
                        drawCircle(
                            color = Color(0xFFE2EDFE),
                            radius = 190.dp.toPx(),
                            center = Offset(size.width * 0.88f, size.height * 0.14f)
                        )
                        drawCircle(
                            color = Color(0xFFEBF3FF),
                            radius = 165.dp.toPx(),
                            center = Offset(size.width * 0.12f, size.height * 0.86f)
                        )
                    }
                }

            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 24.dp, vertical = 20.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center
            ) {
                Surface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .shadow(4.dp, RoundedCornerShape(28.dp)),
                    shape = RoundedCornerShape(28.dp),
                    color = Color.White,
                    border = BorderStroke(1.dp, Color(0xFFE2E8F0))
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 24.dp, vertical = 28.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Text(
                            text = "أكمل ملفك الشخصي",
                            fontSize = 22.sp,
                            fontWeight = FontWeight.Bold,
                            fontFamily = TajawalFontFamily,
                            color = Color(0xFF0F172A),
                            textAlign = TextAlign.Center
                        )

                        Spacer(modifier = Modifier.height(6.dp))

                        Text(
                            text = "اختر صورة شخصية واسماً يظهر لأصدقائك في المحله جات",
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Normal,
                            fontFamily = TajawalFontFamily,
                            color = Color(0xFF64748B),
                            textAlign = TextAlign.Center
                        )

                        Spacer(modifier = Modifier.height(24.dp))

                        Box(
                            modifier = Modifier
                                .size(124.dp)
                                .clickable(enabled = !isSaving) {
                                    imagePickerLauncher.launch("image/*")
                                },
                            contentAlignment = Alignment.Center
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(116.dp)
                                    .shadow(4.dp, CircleShape)
                                    .clip(CircleShape)
                                    .background(
                                        Brush.linearGradient(
                                            colors = listOf(Color(0xFFEFF6FF), Color(0xFFDBEAFE))
                                        )
                                    )
                                    .border(3.dp, Color(0xFF2563EB), CircleShape),
                                contentAlignment = Alignment.Center
                            ) {
                                val previewModel: Any? = selectedAvatarUri
                                    ?: existingAvatarUrl.takeIf { it.isNotBlank() }?.let { resolveMediaUrl(context, it) }

                                if (previewModel != null) {
                                    AsyncImage(
                                        model = previewModel,
                                        contentDescription = "الصورة الشخصية",
                                        contentScale = ContentScale.Crop,
                                        modifier = Modifier.fillMaxSize()
                                    )
                                } else {
                                    Icon(
                                        imageVector = Icons.Default.Person,
                                        contentDescription = "اختر صورة",
                                        tint = Color(0xFF2563EB),
                                        modifier = Modifier.size(54.dp)
                                    )
                                }
                            }

                            Box(
                                modifier = Modifier
                                    .align(Alignment.BottomEnd)
                                    .offset(x = (-4).dp, y = (-4).dp)
                                    .size(36.dp)
                                    .shadow(3.dp, CircleShape)
                                    .clip(CircleShape)
                                    .background(Color(0xFF2563EB))
                                    .border(2.dp, Color.White, CircleShape),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = Icons.Default.AddAPhoto,
                                    contentDescription = "تغيير الصورة",
                                    tint = Color.White,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }

                        Spacer(modifier = Modifier.height(8.dp))

                        Text(
                            text = if (selectedAvatarUri != null) "تم اختيار الصورة ✓ (اضغط للتغيير)" else "اضغط لاختيار صورة من المعرض",
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Medium,
                            fontFamily = TajawalFontFamily,
                            color = Color(0xFF2563EB)
                        )

                        Spacer(modifier = Modifier.height(22.dp))

                        Column(modifier = Modifier.fillMaxWidth()) {
                            Text(
                                text = "الاسم الظاهر",
                                fontSize = 14.sp,
                                fontWeight = FontWeight.SemiBold,
                                fontFamily = TajawalFontFamily,
                                color = Color(0xFF1E293B)
                            )

                            Spacer(modifier = Modifier.height(8.dp))

                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(52.dp)
                                    .clip(RoundedCornerShape(26.dp))
                                    .background(Color(0xFFF1F6FB))
                                    .border(1.dp, Color(0xFFE2EAFD), RoundedCornerShape(26.dp))
                                    .padding(horizontal = 16.dp),
                                contentAlignment = Alignment.CenterStart
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Icon(
                                        imageVector = Icons.Outlined.Badge,
                                        contentDescription = null,
                                        tint = Color(0xFF2563EB),
                                        modifier = Modifier.size(20.dp)
                                    )

                                    Spacer(modifier = Modifier.width(12.dp))

                                    BasicTextField(
                                        value = displayName,
                                        onValueChange = { displayName = it },
                                        textStyle = TextStyle(
                                            fontSize = 15.sp,
                                            fontFamily = TajawalFontFamily,
                                            color = Color(0xFF0F172A),
                                            fontWeight = FontWeight.Medium
                                        ),
                                        singleLine = true,
                                        enabled = !isSaving,
                                        keyboardOptions = KeyboardOptions(
                                            keyboardType = KeyboardType.Text,
                                            imeAction = ImeAction.Done
                                        ),
                                        keyboardActions = KeyboardActions(
                                            onDone = { saveProfile() }
                                        ),
                                        cursorBrush = SolidColor(Color(0xFF2563EB)),
                                        modifier = Modifier.fillMaxWidth(),
                                        decorationBox = { innerTextField ->
                                            if (displayName.isEmpty()) {
                                                Text(
                                                    text = "اكتب اسمك هنا...",
                                                    fontSize = 14.sp,
                                                    fontFamily = TajawalFontFamily,
                                                    color = Color(0xFF94A3B8)
                                                )
                                            }
                                            innerTextField()
                                        }
                                    )
                                }
                            }
                        }

                        Spacer(modifier = Modifier.height(24.dp))

                        Button(
                            onClick = { saveProfile() },
                            enabled = !isSaving,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = Color(0xFF2563EB),
                                disabledContainerColor = Color(0xFF93C5FD)
                            ),
                            shape = RoundedCornerShape(25.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(50.dp)
                        ) {
                            if (isSaving) {
                                CircularProgressIndicator(
                                    color = Color.White,
                                    modifier = Modifier.size(22.dp),
                                    strokeWidth = 2.5.dp
                                )
                                Spacer(modifier = Modifier.width(10.dp))
                                Text(
                                    text = "جارٍ الحفظ...",
                                    fontSize = 15.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    fontFamily = TajawalFontFamily,
                                    color = Color.White
                                )
                            } else {
                                Icon(
                                    imageVector = Icons.Default.Check,
                                    contentDescription = null,
                                    tint = Color.White,
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(
                                    text = "حفظ",
                                    fontSize = 16.sp,
                                    fontWeight = FontWeight.Bold,
                                    fontFamily = TajawalFontFamily,
                                    color = Color.White
                                )
                            }
                        }

                        Spacer(modifier = Modifier.height(10.dp))

                        OutlinedButton(
                            onClick = { skipSetup() },
                            enabled = !isSaving,
                            shape = RoundedCornerShape(25.dp),
                            border = BorderStroke(1.dp, Color(0xFFCBD5E1)),
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(48.dp)
                        ) {
                            Text(
                                text = "تخطي",
                                fontSize = 15.sp,
                                fontWeight = FontWeight.SemiBold,
                                fontFamily = TajawalFontFamily,
                                color = Color(0xFF475569)
                            )
                        }
                    }
                }
            }
            }
        }
    }
}
