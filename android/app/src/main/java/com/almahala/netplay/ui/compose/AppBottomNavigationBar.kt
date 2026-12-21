package com.almahala.netplay.ui.compose

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.navigation.NavController
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.compose.currentBackStackEntryAsState

@Composable
fun AppBottomNavigationBar(
    navController: NavController,
    modifier: Modifier = Modifier
) {
    val navBackStackEntry by navController.currentBackStackEntryAsState()
    val currentRoute = navBackStackEntry?.destination?.route ?: BottomTab.Chat.route

    fun navigateTo(tab: BottomTab) {
        if (currentRoute != tab.route) {
            navController.navigate(tab.route) {
                popUpTo(navController.graph.findStartDestination().id) {
                    saveState = true
                }
                launchSingleTop = true
                restoreState = true
            }
        }
    }

    val tokens = appTokens()
    val isBlueGlass = tokens.isBlueGlass
    val barShape = if (isBlueGlass) RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp) else RoundedCornerShape(0.dp)

    val navBottomInset = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()

    Box(
        modifier = modifier
            .fillMaxWidth()
            .background(Color.Transparent),
        contentAlignment = Alignment.BottomCenter
    ) {
        // Main Navigation Bar Container extending cleanly behind system gesture/3-button bar
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(66.dp + navBottomInset)
                .shadow(
                    elevation = if (isBlueGlass) 14.dp else 2.dp,
                    shape = barShape,
                    ambientColor = if (isBlueGlass) tokens.primary.copy(alpha = 0.25f) else Color.Black.copy(alpha = 0.08f),
                    spotColor = if (isBlueGlass) tokens.primary.copy(alpha = 0.28f) else Color.Black.copy(alpha = 0.08f)
                )
                .clip(barShape)
                .background(
                    if (isBlueGlass) {
                        Brush.verticalGradient(
                            colors = listOf(Color(0xEEFFFFFF), Color(0xE8EAF4FF), Color(0xF0DFEEFF))
                        )
                    } else {
                        Brush.verticalGradient(listOf(tokens.navBarBg, tokens.navBarBg))
                    }
                )
                .border(
                    width = 1.dp,
                    color = if (isBlueGlass) Color.White.copy(alpha = 0.92f) else tokens.navBarBorder,
                    shape = barShape
                )
                .padding(bottom = navBottomInset)
        ) {
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceAround
            ) {
                // 1. الدردشات (Chat) - Right side in RTL
                BottomNavItem(
                    tab = BottomTab.Chat,
                    isSelected = currentRoute == BottomTab.Chat.route,
                    onClick = { navigateTo(BottomTab.Chat) }
                )

                // 2. الحالات (Stories) - Next to Chat
                BottomNavItem(
                    tab = BottomTab.Stories,
                    isSelected = currentRoute == BottomTab.Stories.route,
                    onClick = { navigateTo(BottomTab.Stories) }
                )

                // Space for Center FAB (الغرف)
                Spacer(modifier = Modifier.width(72.dp))

                // 4. المكالمات (Calls)
                BottomNavItem(
                    tab = BottomTab.Calls,
                    isSelected = currentRoute == BottomTab.Calls.route,
                    onClick = { navigateTo(BottomTab.Calls) }
                )

                // 5. الأصدقاء (Friends) - Left side in RTL
                BottomNavItem(
                    tab = BottomTab.Friends,
                    isSelected = currentRoute == BottomTab.Friends.route,
                    onClick = { navigateTo(BottomTab.Friends) }
                )
            }
        }

        // Center Floating Glass Orb Button (الغرف) positioned relative to the icon row above system inset
        val isRoomsSelected = currentRoute == BottomTab.Rooms.route
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier
                .padding(bottom = navBottomInset)
                .offset(y = (-12).dp)
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null
                ) {
                    navigateTo(BottomTab.Rooms)
                }
        ) {
            Box(
                modifier = Modifier
                    .size(62.dp)
                    .clip(CircleShape)
                    .background(
                        if (isBlueGlass) {
                            Brush.radialGradient(
                                colors = listOf(Color(0xFF55B7FF).copy(alpha = 0.45f), Color.White.copy(alpha = 0.85f))
                            )
                        } else {
                            Brush.radialGradient(listOf(Color.Transparent, Color.Transparent))
                        }
                    ),
                contentAlignment = Alignment.Center
            ) {
                Box(
                    modifier = Modifier
                        .size(54.dp)
                        .shadow(
                            elevation = if (isRoomsSelected) (if (isBlueGlass) 14.dp else 10.dp) else 8.dp,
                            shape = CircleShape,
                            ambientColor = tokens.primary.copy(alpha = 0.55f),
                            spotColor = tokens.primary.copy(alpha = 0.60f)
                        )
                        .clip(CircleShape)
                        .background(
                            Brush.linearGradient(
                                colors = if (isBlueGlass) {
                                    listOf(Color(0xFF66C2FF), Color(0xFF0878F9), Color(0xFF0645B5))
                                } else {
                                    listOf(Color(0xFF3B82F6), Color(0xFF2563EB), Color(0xFF1D4ED8))
                                }
                            )
                        )
                        .border(
                            width = if (isBlueGlass) 2.2.dp else 2.5.dp,
                            color = if (isRoomsSelected) Color.White else tokens.navBarBg,
                            shape = CircleShape
                        ),
                    contentAlignment = Alignment.Center
                ) {
                    // Crisp 4-tile Rooms emblem matching the reference design
                    Canvas(modifier = Modifier.size(24.dp)) {
                        val w = size.width
                        val gap = w * 0.16f
                        val tile = (w - gap) / 2f
                        val cr = CornerRadius(w * 0.18f, w * 0.18f)

                        drawRoundRect(color = Color.White, topLeft = Offset(0f, 0f), size = Size(tile, tile), cornerRadius = cr)
                        drawRoundRect(color = Color.White.copy(alpha = 0.92f), topLeft = Offset(tile + gap, 0f), size = Size(tile, tile), cornerRadius = cr)
                        drawRoundRect(color = Color.White.copy(alpha = 0.92f), topLeft = Offset(0f, tile + gap), size = Size(tile, tile), cornerRadius = cr)
                        drawRoundRect(color = Color.White, topLeft = Offset(tile + gap, tile + gap), size = Size(tile, tile), cornerRadius = cr)
                    }
                }
            }

            Spacer(modifier = Modifier.height(2.dp))

            Text(
                text = "الغرف",
                color = if (isRoomsSelected) tokens.primary else tokens.textSecondary,
                fontSize = 11.5.sp,
                fontFamily = TajawalFontFamily,
                fontWeight = if (isRoomsSelected) FontWeight.Bold else FontWeight.Medium
            )

            if (isRoomsSelected && isBlueGlass) {
                Spacer(modifier = Modifier.height(2.dp))
                Box(
                    modifier = Modifier
                        .width(24.dp)
                        .height(3.dp)
                        .clip(CircleShape)
                        .background(tokens.primary)
                )
            }
        }
    }
}

@Composable
private fun BottomNavItem(
    tab: BottomTab,
    isSelected: Boolean,
    onClick: () -> Unit
) {
    val tokens = appTokens()
    val contentColor by animateColorAsState(
        targetValue = if (isSelected) tokens.primary else tokens.textSecondary,
        label = "nav_color"
    )

    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
        modifier = Modifier
            .clip(RoundedCornerShape(14.dp))
            .background(if (isSelected && tokens.isBlueGlass) tokens.primarySoft.copy(alpha = 0.7f) else Color.Transparent)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onClick
            )
            .padding(horizontal = 10.dp, vertical = 5.dp)
    ) {
        Icon(
            imageVector = tab.icon,
            contentDescription = tab.title,
            tint = contentColor,
            modifier = Modifier.size(23.dp)
        )

        Spacer(modifier = Modifier.height(2.dp))

        Text(
            text = tab.title,
            color = contentColor,
            fontSize = 11.sp,
            fontFamily = TajawalFontFamily,
            fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium
        )
    }
}
