package com.almahala.admin.ui.compose

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.almahala.admin.network.AdminApiClient

@Composable
fun AdminLoginScreen(
    isLoading: Boolean,
    errorMessage: String?,
    onGoogleSignInClick: () -> Unit
) {
    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(ConsoleBgDark)
                .statusBarsPadding()
                .navigationBarsPadding()
        ) {
            // Subtle technical grid backdrop (distinct operations console look)
            Canvas(modifier = Modifier.fillMaxSize()) {
                val step = 36.dp.toPx()
                val lineColor = Color(0xFF131D2E)
                var x = 0f
                while (x < size.width) {
                    drawLine(lineColor, Offset(x, 0f), Offset(x, size.height), strokeWidth = 1f)
                    x += step
                }
                var y = 0f
                while (y < size.height) {
                    drawLine(lineColor, Offset(0f, y), Offset(size.width, y), strokeWidth = 1f)
                    y += step
                }
            }

            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 20.dp, vertical = 28.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.SpaceBetween
            ) {
                // Top Security Header Strip
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = ConsolePanelDark,
                    border = BorderStroke(1.dp, ConsoleBorderDark)
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(8.dp)
                                .clip(RoundedCornerShape(2.dp))
                                .background(CommandEmerald)
                        )
                        Text(
                            text = "بوابة الإدارة المستقلة • ACCESS RESTRICTED",
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            fontFamily = TajawalFontFamily,
                            color = CommandEmerald
                        )
                    }
                }

                // Center Command Identity & Gate
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Surface(
                        shape = RoundedCornerShape(18.dp),
                        color = ConsolePanelDark,
                        border = BorderStroke(1.5.dp, CommandEmerald),
                        modifier = Modifier.size(84.dp)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = Icons.Default.Terminal,
                                contentDescription = "المحله ادمن",
                                tint = CommandEmerald,
                                modifier = Modifier.size(42.dp)
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(16.dp))

                    Text(
                        text = "المحله ادمن",
                        fontSize = 32.sp,
                        fontWeight = FontWeight.Black,
                        fontFamily = TajawalFontFamily,
                        color = ConsoleTextPrimaryDark
                    )

                    Spacer(modifier = Modifier.height(4.dp))

                    Text(
                        text = "نظام التحكم المركزي وإدارة المنصة",
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Medium,
                        fontFamily = TajawalFontFamily,
                        color = ConsoleTextMutedDark
                    )

                    Spacer(modifier = Modifier.height(26.dp))

                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = ConsolePanelDark,
                        border = BorderStroke(1.dp, ConsoleBorderDark),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(20.dp),
                            verticalArrangement = Arrangement.spacedBy(14.dp)
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Shield,
                                    contentDescription = null,
                                    tint = CommandGold,
                                    modifier = Modifier.size(20.dp)
                                )
                                Text(
                                    text = "تحقق صلاحية المدير الأعلى",
                                    fontSize = 16.sp,
                                    fontWeight = FontWeight.Bold,
                                    fontFamily = TajawalFontFamily,
                                    color = ConsoleTextPrimaryDark
                                )
                            }

                            Surface(
                                shape = RoundedCornerShape(10.dp),
                                color = ConsoleElevatedDark,
                                border = BorderStroke(1.dp, ConsoleBorderDark),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Row(
                                    modifier = Modifier.padding(12.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Key,
                                        contentDescription = null,
                                        tint = CommandGold,
                                        modifier = Modifier.size(18.dp)
                                    )
                                    Column {
                                        Text(
                                            text = "الحساب المعتمد الوحيد للدخول",
                                            fontSize = 11.sp,
                                            fontFamily = TajawalFontFamily,
                                            color = ConsoleTextMutedDark
                                        )
                                        Text(
                                            text = AdminApiClient.ALLOWED_MANAGER_EMAIL,
                                            fontSize = 14.sp,
                                            fontWeight = FontWeight.Bold,
                                            fontFamily = TajawalFontFamily,
                                            color = CommandEmerald
                                        )
                                    }
                                }
                            }

                            Text(
                                text = "هذا التطبيق مستقل كلياً عن تطبيق المستخدمين ويسمح فقط بدخول المدير العام للتحكم بالحسابات والصلاحيات والبيانات والإشعارات.",
                                fontSize = 12.sp,
                                lineHeight = 19.sp,
                                fontFamily = TajawalFontFamily,
                                color = ConsoleTextMutedDark
                            )

                            AnimatedVisibility(
                                visible = !errorMessage.isNullOrBlank(),
                                enter = fadeIn(),
                                exit = fadeOut()
                            ) {
                                errorMessage?.let { err ->
                                    Surface(
                                        shape = RoundedCornerShape(10.dp),
                                        color = Color(0xFF2D1215),
                                        border = BorderStroke(1.dp, CommandRose),
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        Text(
                                            text = err,
                                            color = Color(0xFFFCA5A5),
                                            fontSize = 12.sp,
                                            fontWeight = FontWeight.Bold,
                                            fontFamily = TajawalFontFamily,
                                            textAlign = TextAlign.Center,
                                            modifier = Modifier.padding(10.dp)
                                        )
                                    }
                                }
                            }

                            Button(
                                onClick = onGoogleSignInClick,
                                enabled = !isLoading,
                                shape = RoundedCornerShape(10.dp),
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = CommandEmerald,
                                    contentColor = Color(0xFF042F2E),
                                    disabledContainerColor = Color(0xFF065F46)
                                ),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(52.dp)
                            ) {
                                if (isLoading) {
                                    CircularProgressIndicator(
                                        color = Color.White,
                                        modifier = Modifier.size(22.dp),
                                        strokeWidth = 2.5.dp
                                    )
                                } else {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                                    ) {
                                        Surface(
                                            shape = RoundedCornerShape(6.dp),
                                            color = Color.White,
                                            modifier = Modifier.size(26.dp)
                                        ) {
                                            Box(contentAlignment = Alignment.Center) {
                                                Canvas(modifier = Modifier.size(16.dp)) {
                                                    val sw = size.minDimension * 0.22f
                                                    val inset = sw / 2f
                                                    val arcSize = Size(size.width - sw, size.height - sw)
                                                    val tl = Offset(inset, inset)
                                                    drawArc(Color(0xFFEA4335), -145f, 105f, false, tl, arcSize, style = Stroke(sw, cap = StrokeCap.Butt))
                                                    drawArc(Color(0xFFFBBC05), 150f, 65f, false, tl, arcSize, style = Stroke(sw, cap = StrokeCap.Butt))
                                                    drawArc(Color(0xFF34A853), 45f, 105f, false, tl, arcSize, style = Stroke(sw, cap = StrokeCap.Butt))
                                                    drawArc(Color(0xFF4285F4), -5f, 52f, false, tl, arcSize, style = Stroke(sw, cap = StrokeCap.Butt))
                                                    drawLine(Color(0xFF4285F4), Offset(size.width * 0.50f, size.height * 0.50f), Offset(size.width - inset * 0.6f, size.height * 0.50f), sw)
                                                }
                                            }
                                        }
                                        Text(
                                            text = "تسجيل الدخول عبر Google (المدير)",
                                            fontSize = 15.sp,
                                            fontWeight = FontWeight.ExtraBold,
                                            fontFamily = TajawalFontFamily
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                Text(
                    text = "المحله ادمن • إصدار الإدارة المستقل",
                    fontSize = 11.sp,
                    fontFamily = TajawalFontFamily,
                    color = ConsoleTextMutedDark.copy(alpha = 0.7f)
                )
            }
        }
    }
}
