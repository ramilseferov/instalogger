package com.instalogger.app.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.instalogger.app.Screen
import com.instalogger.app.ui.animation.MotionSpecs
import com.instalogger.app.ui.animation.bouncyClickable
import com.instalogger.app.ui.theme.InstagramLikeRed

private val NavIndicatorSpring = spring<Float>(
    dampingRatio = 0.85f,
    stiffness = 460f
)

/**
 * Modern minimal Instagram-style bottom navigation bar:
 * - Clean hairline top divider over crisp neutral surface (no heavy boxed pill border)
 * - Authentic Instagram Outlined -> Filled icon transition with subtle spring pop
 * - Full >= 48dp accessible hit area per destination
 */
@Composable
fun AnimatedBottomBar(
    items: List<Screen>,
    currentRoute: String?,
    unreadCount: Int,
    onItemSelected: (Screen) -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        color = MaterialTheme.colorScheme.surface,
        tonalElevation = 0.dp
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .windowInsetsPadding(WindowInsets.navigationBars)
        ) {
            HorizontalDivider(
                thickness = 0.5.dp,
                color = MaterialTheme.colorScheme.outlineVariant
            )

            BoxWithConstraints(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(60.dp)
                    .padding(horizontal = 8.dp)
            ) {
                val itemCount = items.size.coerceAtLeast(1)
                val tabWidth = maxWidth / itemCount
                val tabWidthPx = with(LocalDensity.current) { tabWidth.toPx() }.coerceAtLeast(1f)

                val selectedIndex = items.indexOfFirst { it.route == currentRoute }.coerceIn(0, itemCount - 1)
                val indicatorOffset = remember { Animatable(selectedIndex.toFloat()) }

                LaunchedEffect(selectedIndex) {
                    indicatorOffset.animateTo(
                        targetValue = selectedIndex.toFloat(),
                        animationSpec = NavIndicatorSpring
                    )
                }

                // Subtle 2dp Instagram top active indicator bar
                Box(
                    modifier = Modifier
                        .width(tabWidth)
                        .align(Alignment.TopStart)
                        .graphicsLayer {
                            translationX = indicatorOffset.value * tabWidthPx
                        },
                    contentAlignment = Alignment.TopCenter
                ) {
                    Box(
                        modifier = Modifier
                            .width(26.dp)
                            .height(2.dp)
                            .clip(CircleShape)
                            .background(MaterialTheme.colorScheme.onSurface)
                    )
                }

                val baseLabelStyle = MaterialTheme.typography.labelSmall

                Row(
                    modifier = Modifier.fillMaxSize(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    items.forEach { screen ->
                        val isSelected = currentRoute == screen.route
                        val labelText = stringResource(screen.titleRes)
                        val activeVector = if (isSelected) screen.selectedIcon else screen.icon

                        val iconScale by animateFloatAsState(
                            targetValue = if (isSelected) 1.08f else 1.0f,
                            animationSpec = MotionSpecs.SpringBouncy,
                            label = "ig_nav_icon_scale"
                        )

                        val tintColor by animateColorAsState(
                            targetValue = if (isSelected) {
                                MaterialTheme.colorScheme.onSurface
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            },
                            animationSpec = tween(180),
                            label = "ig_nav_tint"
                        )

                        val labelStyle = remember(baseLabelStyle, isSelected) {
                            baseLabelStyle.copy(
                                fontSize = 11.sp,
                                fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal
                            )
                        }

                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxHeight()
                                .sizeIn(minWidth = 48.dp, minHeight = 48.dp)
                                .testTag("nav_tab_${screen.route}")
                                .bouncyClickable(
                                    pressScale = 0.92f,
                                    onClick = { onItemSelected(screen) }
                                ),
                            contentAlignment = Alignment.Center
                        ) {
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.Center
                            ) {
                                Box(
                                    contentAlignment = Alignment.Center,
                                    modifier = Modifier.graphicsLayer {
                                        scaleX = iconScale
                                        scaleY = iconScale
                                    }
                                ) {
                                    if (screen == Screen.Notifications && unreadCount > 0) {
                                        BadgedBox(
                                            badge = {
                                                Badge(
                                                    containerColor = InstagramLikeRed,
                                                    contentColor = Color.White
                                                ) {
                                                    Text(
                                                        text = if (unreadCount > 99) "99+" else unreadCount.toString(),
                                                        fontSize = 10.sp,
                                                        fontWeight = FontWeight.Bold
                                                    )
                                                }
                                            }
                                        ) {
                                            Icon(
                                                imageVector = activeVector,
                                                contentDescription = labelText,
                                                tint = tintColor,
                                                modifier = Modifier.size(24.dp)
                                            )
                                        }
                                    } else {
                                        Icon(
                                            imageVector = activeVector,
                                            contentDescription = labelText,
                                            tint = tintColor,
                                            modifier = Modifier.size(24.dp)
                                        )
                                    }
                                }

                                Spacer(modifier = Modifier.height(3.dp))

                                BasicText(
                                    text = labelText,
                                    style = labelStyle,
                                    color = { tintColor },
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
