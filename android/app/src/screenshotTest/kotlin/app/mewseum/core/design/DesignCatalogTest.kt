package app.mewseum.core.design

import androidx.compose.runtime.Composable
import androidx.compose.ui.tooling.preview.Preview
import com.android.tools.screenshot.PreviewTest

@Preview(name = "light", widthDp = 390, heightDp = 1550)
@Preview(name = "light large text", widthDp = 390, heightDp = 1940, fontScale = 2f)
@Preview(name = "light RTL", widthDp = 390, heightDp = 1550, locale = "ar")
@Preview(name = "light RTL large text", widthDp = 390, heightDp = 1940, locale = "ar", fontScale = 2f)
private annotation class LightCatalog

@Preview(name = "dark", widthDp = 390, heightDp = 1550)
@Preview(name = "dark large text", widthDp = 390, heightDp = 1940, fontScale = 2f)
@Preview(name = "dark RTL", widthDp = 390, heightDp = 1550, locale = "ar")
@Preview(name = "dark RTL large text", widthDp = 390, heightDp = 1940, locale = "ar", fontScale = 2f)
private annotation class DarkCatalog

@PreviewTest
@LightCatalog
@Composable
fun LightDesignCatalog() {
    MewseumTheme(dark = false) { DesignCatalog(dark = false) }
}

@PreviewTest
@DarkCatalog
@Composable
fun DarkDesignCatalog() {
    MewseumTheme(dark = true) { DesignCatalog(dark = true) }
}
