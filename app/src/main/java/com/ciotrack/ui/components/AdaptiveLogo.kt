package com.ciotrack.ui.components

import androidx.compose.foundation.Image
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import com.ciotrack.R

@Composable
fun AdaptiveLogo(
    modifier: Modifier = Modifier,
    contentDescription: String = "CIOTRACK Logo",
    contentScale: ContentScale = ContentScale.Fit
) {
    val isDark = isSystemInDarkTheme()
    Image(
        painter = painterResource(
            id = if (isDark) R.drawable.logo else R.drawable.lightlogo
        ),
        contentDescription = contentDescription,
        modifier = modifier,
        contentScale = contentScale
    )
}