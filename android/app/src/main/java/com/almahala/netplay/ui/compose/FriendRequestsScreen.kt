package com.almahala.netplay.ui.compose

import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowForward
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.PersonAdd
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.navigation.NavController
import coil.compose.SubcomposeAsyncImage
import coil.request.CachePolicy
import coil.request.ImageRequest
import com.almahala.netplay.model.FriendRequestItem
import com.almahala.netplay.network.CloudflareClient

@Composable
fun FriendRequestsScreen(navController: NavController) {
    val context = LocalContext.current
    val tokens = appTokens()
    var requestsList by remember { mutableStateOf<List<FriendRequestItem>>(emptyList()) }
    var isLoading by remember { mutableStateOf(true) }
    var selectedTab by remember { mutableStateOf(0) } // 0 for Received, 1 for Sent

    fun loadData() {
        isLoading = true
        CloudflareClient.getIncomingRequests(context) { requests ->
            requestsList = requests ?: emptyList()
            isLoading = false
        }
    }

    LaunchedEffect(Unit) {
        loadData()
    }

    BlueGlassWaveBackground(modifier = Modifier.fillMaxSize()) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(if (tokens.isBlueGlass) Color.Transparent else tokens.background)
        ) {
            // Glass Header
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .statusBarsPadding()
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Surface(
                    onClick = { navController.popBackStack() },
                    shape = CircleShape,
                    color = if (tokens.isBlueGlass) Color(0xECFFFFFF) else tokens.surfaceVariant,
                    border = BorderStroke(1.dp, if (tokens.isBlueGlass) Color.White else tokens.border),
                    shadowElevation = if (tokens.isBlueGlass) 4.dp else 1.dp,
                    modifier = Modifier.size(40.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = Icons.Default.ArrowForward,
                            contentDescription = "رجوع",
                            tint = tokens.primary,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "طلبات الصداقة",
                        color = tokens.textPrimary,
                        fontSize = 19.sp,
                        fontWeight = FontWeight.ExtraBold,
                        fontFamily = TajawalFontFamily
                    )
                    Text(
                        text = "إدارة الدعوات الواردة والمرسلة",
                        color = tokens.textSecondary,
                        fontSize = 11.5.sp,
                        fontFamily = TajawalFontFamily
                    )
                }
                BlueGlassHexIconBadge(
                    icon = Icons.Default.PersonAdd,
                    size = 48.dp
                )
            }

            // Glass Tabs
            Surface(
                shape = RoundedCornerShape(20.dp),
                color = if (tokens.isBlueGlass) tokens.pillBg else tokens.surfaceVariant,
                border = BorderStroke(1.dp, tokens.border),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 6.dp)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(4.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .height(38.dp)
                            .clip(RoundedCornerShape(16.dp))
                            .background(
                                if (selectedTab == 0) Brush.horizontalGradient(listOf(tokens.primaryLight, tokens.primaryDark))
                                else Brush.horizontalGradient(listOf(Color.Transparent, Color.Transparent))
                            )
                            .clickable { selectedTab = 0 },
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = "الواردة • ${requestsList.size}",
                            color = if (selectedTab == 0) Color.White else tokens.textSecondary,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Bold,
                            fontFamily = TajawalFontFamily
                        )
                    }

                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .height(38.dp)
                            .clip(RoundedCornerShape(16.dp))
                            .background(
                                if (selectedTab == 1) Brush.horizontalGradient(listOf(tokens.primaryLight, tokens.primaryDark))
                                else Brush.horizontalGradient(listOf(Color.Transparent, Color.Transparent))
                            )
                            .clickable { selectedTab = 1 },
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = "المرسلة • 0",
                            color = if (selectedTab == 1) Color.White else tokens.textSecondary,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Bold,
                            fontFamily = TajawalFontFamily
                        )
                    }
                }
            }

            if (isLoading) {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(color = tokens.primary)
                }
            } else {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(
                        start = 16.dp,
                        end = 16.dp,
                        top = 10.dp,
                        bottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding() + 24.dp
                    ),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    if (selectedTab == 0) {
                        item {
                            BlueGlassSectionHeader(
                                title = "طلبات واردة",
                                icon = Icons.Default.PersonAdd,
                                showSlashes = true
                            )
                        }
                        if (requestsList.isEmpty()) {
                            item {
                                BlueGlassSurfaceCard(
                                    cornerRadius = 20.dp,
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(vertical = 32.dp, horizontal = 16.dp),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Text(
                                            text = "لا توجد طلبات صداقة واردة حالياً",
                                            color = tokens.textSecondary,
                                            fontSize = 13.5.sp,
                                            fontFamily = TajawalFontFamily
                                        )
                                    }
                                }
                            }
                        }
                        items(requestsList) { req ->
                            RequestItem(
                                req = req,
                                onAccept = {
                                    CloudflareClient.respondFriendRequest(context, req.id, "accepted") { success ->
                                        if (success) {
                                            Toast.makeText(context, "تم القبول", Toast.LENGTH_SHORT).show()
                                            loadData()
                                        }
                                    }
                                },
                                onReject = {
                                    CloudflareClient.respondFriendRequest(context, req.id, "rejected") { success ->
                                        if (success) {
                                            Toast.makeText(context, "تم الرفض", Toast.LENGTH_SHORT).show()
                                            loadData()
                                        }
                                    }
                                }
                            )
                        }
                    } else {
                        item {
                            BlueGlassSectionHeader(
                                title = "دعوات مرسلة",
                                icon = Icons.Default.PersonAdd,
                                showSlashes = true
                            )
                        }
                        item {
                            BlueGlassSurfaceCard(
                                cornerRadius = 20.dp,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(vertical = 32.dp, horizontal = 16.dp),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text(
                                        text = "لا توجد دعوات مرسلة حالياً",
                                        color = tokens.textSecondary,
                                        fontSize = 13.5.sp,
                                        fontFamily = TajawalFontFamily
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun RequestItem(
    req: FriendRequestItem,
    onAccept: () -> Unit,
    onReject: () -> Unit
) {
    val tokens = appTokens()
    val context = LocalContext.current
    val reqName = req.fromUsername.ifEmpty { req.username }.ifEmpty { req.name }
    val reqInitial = reqName.take(1).uppercase().ifEmpty { "ص" }
    val reqAvatarModel = CloudflareClient.resolveAvatarModel(context, req.avatarUrl, req.fromUserId, reqName)

    BlueGlassSurfaceCard(
        cornerRadius = 20.dp,
        elevation = 4.dp,
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier.weight(1f)
            ) {
                Box(
                    modifier = Modifier
                        .size(46.dp)
                        .clip(CircleShape)
                        .background(Brush.linearGradient(listOf(tokens.primaryLight, tokens.primaryDark))),
                    contentAlignment = Alignment.Center
                ) {
                    if (reqAvatarModel.toString().isNotBlank()) {
                        SubcomposeAsyncImage(
                            model = ImageRequest.Builder(context)
                                .data(reqAvatarModel)
                                .crossfade(true)
                                .diskCachePolicy(CachePolicy.ENABLED)
                                .memoryCachePolicy(CachePolicy.ENABLED)
                                .build(),
                            contentDescription = reqName,
                            modifier = Modifier.fillMaxSize().clip(CircleShape),
                            contentScale = ContentScale.Crop,
                            loading = {
                                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                                    Text(reqInitial, color = Color.White, fontWeight = FontWeight.Bold, fontSize = 16.sp)
                                }
                            },
                            error = {
                                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                                    Text(reqInitial, color = Color.White, fontWeight = FontWeight.Bold, fontSize = 16.sp)
                                }
                            }
                        )
                    } else {
                        Text(
                            text = reqInitial,
                            color = Color.White,
                            fontWeight = FontWeight.Bold,
                            fontSize = 16.sp
                        )
                    }
                }
                Column {
                    Text(
                        text = req.username.ifEmpty { req.name },
                        color = tokens.textPrimary,
                        fontWeight = FontWeight.Bold,
                        fontSize = 14.5.sp,
                        fontFamily = TajawalFontFamily
                    )
                    Text(
                        text = "طلب صداقة جديد",
                        color = tokens.textSecondary,
                        fontSize = 12.sp,
                        fontFamily = TajawalFontFamily
                    )
                }
            }

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(38.dp)
                        .clip(CircleShape)
                        .background(Brush.linearGradient(listOf(tokens.primaryLight, tokens.primaryDark)))
                        .clickable(onClick = onAccept),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(Icons.Default.Check, contentDescription = "قبول", tint = Color.White, modifier = Modifier.size(19.dp))
                }
                Surface(
                    onClick = onReject,
                    shape = CircleShape,
                    color = tokens.pillBg,
                    border = BorderStroke(1.dp, tokens.border),
                    modifier = Modifier.size(38.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(Icons.Default.Close, contentDescription = "رفض", tint = tokens.textSecondary, modifier = Modifier.size(18.dp))
                    }
                }
            }
        }
    }
}
