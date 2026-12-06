package com.alline.chat

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.background
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.Image
import androidx.compose.ui.unit.dp

/**
 * What the app shows before it has anything real to show: the Alline wordmark,
 * the app's own loader, nothing else.
 *
 * It covers the whole window rather than sitting inside a screen, so nobody
 * watches the inbox assemble itself — an empty list, then a flash of rows, then
 * avatars arriving — which is the difference between "loading" and "broken".
 *
 * The wordmark is set rather than drawn from an asset: there is no "Alline"
 * lettering in res/drawable, and inventing one as a hand-traced vector would
 * put a second, slightly-wrong version of the brand in the app. Set in the
 * app's own extrabold face with the brand gradient, it is the same lettering
 * everything else uses.
 */
@Composable
fun LaunchScreen(modifier: Modifier = Modifier) {
    Box(
        modifier = modifier
            .fillMaxSize()
            .background(AppTheme.screenBg),
        contentAlignment = Alignment.Center
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            // The full logo, the same mark the web sidebar shows — converted
            // from the one brand SVG rather than re-drawn, so there is exactly
            // one Alline wordmark across the product.
            Image(
                painter = painterResource(id = R.drawable.alline_wordmark),
                contentDescription = "Alline",
                modifier = Modifier.width(200.dp)
            )

            // The app's standard spinner — the same one every other waiting
            // state uses, so the launch screen is not a bespoke loader nobody
            // else shares.
            AppLoader(
                modifier = Modifier.padding(top = 34.dp),
                color = AppTheme.textPrimary.copy(alpha = 0.75f),
                size = 30.dp
            )
        }
    }
}
