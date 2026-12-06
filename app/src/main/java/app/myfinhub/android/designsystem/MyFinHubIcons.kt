package app.myfinhub.android.designsystem

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.ImageVector.Builder
import androidx.compose.ui.graphics.vector.PathBuilder
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.unit.dp

/**
 * Curated static icon registry for the native Android product.
 *
 * One rounded 1.8dp stroke language is used across navigation, filters, finance semantics and
 * common categories. Feature screens depend on semantic names here, so Android never needs a
 * desktop-style icon picker and the whole visual vocabulary remains replaceable in one place.
 */
object MyFinHubIcons {
    val Add by lazy { icon("MyFinHubAdd") { strokePath { moveTo(12f, 5f); lineTo(12f, 19f); moveTo(5f, 12f); lineTo(19f, 12f) } } }
    val Back by lazy { icon("MyFinHubBack", autoMirror = true) { strokePath { moveTo(19f, 12f); lineTo(5f, 12f); moveTo(11f, 6f); lineTo(5f, 12f); lineTo(11f, 18f) } } }
    val Search by lazy { icon("MyFinHubSearch") { strokePath { circle(10.5f, 10.5f, 5.5f); moveTo(14.5f, 14.5f); lineTo(20f, 20f) } } }
    val Clear by lazy {
        icon("MyFinHubClear") {
            strokePath {
                moveTo(6f, 6f); lineTo(18f, 18f)
                moveTo(18f, 6f); lineTo(6f, 18f)
            }
        }
    }
    val ChevronDown by lazy { icon("MyFinHubChevronDown") { strokePath { moveTo(6f, 9f); lineTo(12f, 15f); lineTo(18f, 9f) } } }
    val Visibility by lazy {
        icon("MyFinHubVisibility") { strokePath {
            moveTo(3f, 12f); curveTo(6.5f, 6.8f, 17.5f, 6.8f, 21f, 12f)
            curveTo(17.5f, 17.2f, 6.5f, 17.2f, 3f, 12f); close(); circle(12f, 12f, 2.5f)
        } }
    }
    val VisibilityOff by lazy {
        icon("MyFinHubVisibilityOff") { strokePath {
            // Break the eye outline and pupil at the diagonal; no overlapping strokes.
            moveTo(3f, 3f); lineTo(21f, 21f)
            moveTo(10f, 7.2f); curveTo(14.5f, 6.1f, 18.7f, 8.3f, 21f, 12f)
            curveTo(20.3f, 13.1f, 19.5f, 14f, 18.6f, 14.8f)
            moveTo(6.6f, 8.4f); curveTo(5.2f, 9.3f, 4f, 10.5f, 3f, 12f)
            curveTo(5.8f, 16.4f, 11.6f, 18.6f, 16.3f, 16.4f)
            moveTo(9.5f, 11.5f); curveTo(9.1f, 13.3f, 10.7f, 14.9f, 12.5f, 14.5f)
        } }
    }
    val Settings by lazy {
        icon("MyFinHubSettings") { strokePath {
            // Eight radial teeth with a closed outline: settings, not a target.
            moveTo(10.11f, 4.95f); lineTo(10.35f, 2.64f); lineTo(13.65f, 2.64f); lineTo(13.89f, 4.95f)
            lineTo(15.65f, 5.68f); lineTo(17.45f, 4.22f); lineTo(19.78f, 6.55f); lineTo(18.32f, 8.35f)
            lineTo(19.05f, 10.11f); lineTo(21.36f, 10.35f); lineTo(21.36f, 13.65f); lineTo(19.05f, 13.89f)
            lineTo(18.32f, 15.65f); lineTo(19.78f, 17.45f); lineTo(17.45f, 19.78f); lineTo(15.65f, 18.32f)
            lineTo(13.89f, 19.05f); lineTo(13.65f, 21.36f); lineTo(10.35f, 21.36f); lineTo(10.11f, 19.05f)
            lineTo(8.35f, 18.32f); lineTo(6.55f, 19.78f); lineTo(4.22f, 17.45f); lineTo(5.68f, 15.65f)
            lineTo(4.95f, 13.89f); lineTo(2.64f, 13.65f); lineTo(2.64f, 10.35f); lineTo(4.95f, 10.11f)
            lineTo(5.68f, 8.35f); lineTo(4.22f, 6.55f); lineTo(6.55f, 4.22f); lineTo(8.35f, 5.68f)
            close(); circle(12f, 12f, 3f)
        } }
    }

    val Home by lazy {
        icon("MyFinHubHome") { strokePath {
            moveTo(3.5f, 10.5f); lineTo(12f, 3.5f); lineTo(20.5f, 10.5f)
            moveTo(5.5f, 9.2f); lineTo(5.5f, 20f); lineTo(18.5f, 20f); lineTo(18.5f, 9.2f)
            moveTo(9.5f, 20f); lineTo(9.5f, 14.5f); lineTo(14.5f, 14.5f); lineTo(14.5f, 20f)
        } }
    }

    val Activity by lazy {
        icon("MyFinHubActivity") { strokePath {
            moveTo(5f, 4f); lineTo(19f, 4f); lineTo(19f, 20f); lineTo(5f, 20f); close()
            moveTo(8f, 8f); lineTo(9f, 8f); moveTo(12f, 8f); lineTo(16f, 8f)
            moveTo(8f, 12f); lineTo(9f, 12f); moveTo(12f, 12f); lineTo(16f, 12f)
            moveTo(8f, 16f); lineTo(9f, 16f); moveTo(12f, 16f); lineTo(16f, 16f)
        } }
    }

    val Money by lazy {
        icon("MyFinHubMoney") { strokePath {
            moveTo(4f, 6f); lineTo(17f, 6f); curveTo(18.7f, 6f, 20f, 7.3f, 20f, 9f)
            lineTo(20f, 18f); lineTo(4f, 18f); curveTo(2.9f, 18f, 2f, 17.1f, 2f, 16f)
            lineTo(2f, 8f); curveTo(2f, 6.9f, 2.9f, 6f, 4f, 6f)
            moveTo(15f, 10f); lineTo(21f, 10f); lineTo(21f, 14f); lineTo(15f, 14f)
            curveTo(13.9f, 14f, 13f, 13.1f, 13f, 12f); curveTo(13f, 10.9f, 13.9f, 10f, 15f, 10f)
            moveTo(17f, 12f); lineTo(17.1f, 12f)
        } }
    }

    val Plan by lazy {
        icon("MyFinHubPlan") { strokePath {
            moveTo(5f, 5.5f); lineTo(19f, 5.5f); lineTo(19f, 20f); lineTo(5f, 20f); close()
            moveTo(8f, 3.5f); lineTo(8f, 7.5f); moveTo(16f, 3.5f); lineTo(16f, 7.5f)
            moveTo(5f, 9f); lineTo(19f, 9f); moveTo(8.5f, 14.5f); lineTo(11f, 17f); lineTo(16f, 12f)
        } }
    }

    val Insights by lazy {
        icon("MyFinHubInsights") { strokePath {
            moveTo(4f, 20f); lineTo(4f, 14f); lineTo(8f, 14f); lineTo(8f, 20f)
            moveTo(10f, 20f); lineTo(10f, 10f); lineTo(14f, 10f); lineTo(14f, 20f)
            moveTo(16f, 20f); lineTo(16f, 5f); lineTo(20f, 5f); lineTo(20f, 20f)
        } }
    }

    val All by lazy { icon("MyFinHubAll") { strokePath { rect(4f, 4f, 6f, 6f); rect(14f, 4f, 6f, 6f); rect(4f, 14f, 6f, 6f); rect(14f, 14f, 6f, 6f) } } }
    val Income by lazy { icon("MyFinHubIncome") { strokePath { moveTo(12f, 4f); lineTo(12f, 17f); moveTo(7f, 12f); lineTo(12f, 17f); lineTo(17f, 12f); moveTo(5f, 20f); lineTo(19f, 20f) } } }
    val Expense by lazy { icon("MyFinHubExpense") { strokePath { moveTo(12f, 20f); lineTo(12f, 7f); moveTo(7f, 12f); lineTo(12f, 7f); lineTo(17f, 12f); moveTo(5f, 4f); lineTo(19f, 4f) } } }

    val Savings by lazy {
        icon("MyFinHubSavings") { strokePath {
            // Currency-neutral piggy bank; the app is not tied to the dollar.
            moveTo(7f, 7.5f); curveTo(9f, 5.5f, 13.5f, 5.5f, 16f, 7f)
            lineTo(19f, 5.5f); lineTo(19f, 9f); lineTo(21f, 10f)
            lineTo(22f, 10f); lineTo(22f, 15f); lineTo(19f, 15f)
            curveTo(18.5f, 16.5f, 17.5f, 17.5f, 16f, 18f)
            lineTo(16f, 20f); lineTo(13f, 20f); lineTo(12.5f, 18.5f)
            lineTo(9f, 18.5f); lineTo(8f, 20f); lineTo(5f, 20f); lineTo(5f, 17f)
            curveTo(1f, 13.5f, 2.5f, 9.5f, 7f, 7.5f)
            moveTo(2.5f, 11f); curveTo(0.5f, 11f, 1f, 8f, 3f, 8f)
            moveTo(9f, 8.5f); lineTo(13f, 8.5f)
            moveTo(17f, 11.2f); lineTo(17.1f, 11.2f)
        } }
    }

    val Transfer by lazy { icon("MyFinHubTransfer") { strokePath { moveTo(4f, 8f); lineTo(18f, 8f); moveTo(14f, 4f); lineTo(18f, 8f); lineTo(14f, 12f); moveTo(20f, 16f); lineTo(6f, 16f); moveTo(10f, 12f); lineTo(6f, 16f); lineTo(10f, 20f) } } }
    val Attention by lazy { icon("MyFinHubAttention") { strokePath { moveTo(12f, 3f); lineTo(21f, 20f); lineTo(3f, 20f); close(); moveTo(12f, 9f); lineTo(12f, 14f); moveTo(12f, 17f); lineTo(12.1f, 17f) } } }
    val Filter by lazy { icon("MyFinHubFilter") { strokePath {
        moveTo(3f, 7f); lineTo(6f, 7f); circle(9f, 7f, 2.2f); moveTo(12f, 7f); lineTo(21f, 7f)
        moveTo(3f, 12f); lineTo(12f, 12f); circle(15f, 12f, 2.2f); moveTo(18f, 12f); lineTo(21f, 12f)
        moveTo(3f, 17f); lineTo(8f, 17f); circle(11f, 17f, 2.2f); moveTo(14f, 17f); lineTo(21f, 17f)
    } } }

    val Check by lazy { icon("MyFinHubCheck") { strokePath { moveTo(5f, 12f); lineTo(10f, 17f); lineTo(19f, 7f) } } }
    val Calendar by lazy { icon("MyFinHubCalendar") { strokePath {
        rect(4f, 5.5f, 16f, 15f)
        moveTo(8f, 3.5f); lineTo(8f, 7.5f); moveTo(16f, 3.5f); lineTo(16f, 7.5f)
        moveTo(4f, 10f); lineTo(20f, 10f)
        moveTo(8f, 14f); lineTo(9f, 14f); moveTo(12f, 14f); lineTo(13f, 14f)
        moveTo(16f, 14f); lineTo(17f, 14f)
    } } }
    val QrCode by lazy { icon("MyFinHubQrCode") { strokePath {
        rect(3.5f, 3.5f, 6f, 6f); rect(14.5f, 3.5f, 6f, 6f); rect(3.5f, 14.5f, 6f, 6f)
        moveTo(14f, 14f); lineTo(17f, 14f); lineTo(17f, 17f); lineTo(20.5f, 17f); lineTo(20.5f, 20.5f)
        moveTo(14f, 20.5f); lineTo(14f, 17f)
    } } }
    val Camera by lazy { icon("MyFinHubCamera") { strokePath {
        moveTo(3f, 7f); lineTo(7f, 7f); lineTo(9f, 4f); lineTo(15f, 4f); lineTo(17f, 7f)
        lineTo(21f, 7f); lineTo(21f, 20f); lineTo(3f, 20f); close(); circle(12f, 13f, 3.5f)
    } } }
    val Photo by lazy { icon("MyFinHubPhoto") { strokePath {
        rect(3f, 4f, 18f, 16f); circle(8f, 9f, 1.5f)
        moveTo(3f, 17f); lineTo(10f, 12f); lineTo(14f, 16f); lineTo(17f, 13f); lineTo(21f, 17f)
    } } }
    val Message by lazy { icon("MyFinHubMessage") { strokePath {
        moveTo(3f, 4f); lineTo(21f, 4f); lineTo(21f, 17f); lineTo(10f, 17f); lineTo(5f, 21f)
        lineTo(5f, 17f); lineTo(3f, 17f); close()
        moveTo(7f, 9f); lineTo(17f, 9f); moveTo(7f, 12f); lineTo(14f, 12f)
    } } }
    val Tag by lazy { icon("MyFinHubTag") { strokePath {
        moveTo(3f, 4f); lineTo(11f, 4f); lineTo(21f, 14f); lineTo(14f, 21f); lineTo(3f, 10f); close()
        circle(7.5f, 8f, 1.2f)
    } } }
    val Bell by lazy { icon("MyFinHubBell") { strokePath {
        moveTo(4f, 17f); lineTo(6f, 14f); lineTo(6f, 9f); curveTo(6f, 2f, 18f, 2f, 18f, 9f)
        lineTo(18f, 14f); lineTo(20f, 17f); close()
        moveTo(9f, 20f); curveTo(10f, 22f, 14f, 22f, 15f, 20f)
    } } }
    val Info by lazy { icon("MyFinHubInfo") { strokePath {
        circle(12f, 12f, 9f); moveTo(12f, 11f); lineTo(12f, 16f); moveTo(12f, 7.5f); lineTo(12.1f, 7.5f)
    } } }
    val Edit by lazy { icon("MyFinHubEdit") { strokePath {
        moveTo(4f, 15f); lineTo(15.5f, 3.5f); lineTo(20.5f, 8.5f); lineTo(9f, 20f)
        lineTo(3f, 21f); close(); moveTo(12.5f, 6.5f); lineTo(17.5f, 11.5f)
    } } }

    val Account by lazy {
        icon("MyFinHubAccount") { strokePath {
            moveTo(3f, 9f); lineTo(12f, 4f); lineTo(21f, 9f); close(); moveTo(5f, 10.5f); lineTo(19f, 10.5f)
            moveTo(7f, 10.5f); lineTo(7f, 18f); moveTo(12f, 10.5f); lineTo(12f, 18f); moveTo(17f, 10.5f); lineTo(17f, 18f)
            moveTo(4f, 18f); lineTo(20f, 18f); moveTo(3f, 21f); lineTo(21f, 21f)
        } }
    }

    val Card by lazy {
        icon("MyFinHubCard") { strokePath {
            moveTo(4f, 5f); lineTo(20f, 5f); curveTo(21.1f, 5f, 22f, 5.9f, 22f, 7f); lineTo(22f, 17f)
            curveTo(22f, 18.1f, 21.1f, 19f, 20f, 19f); lineTo(4f, 19f); curveTo(2.9f, 19f, 2f, 18.1f, 2f, 17f)
            lineTo(2f, 7f); curveTo(2f, 5.9f, 2.9f, 5f, 4f, 5f); moveTo(2f, 9f); lineTo(22f, 9f); moveTo(6f, 15f); lineTo(10f, 15f)
        } }
    }

    val Goal by lazy { icon("MyFinHubGoal") { strokePath { circle(12f, 12f, 8f); circle(12f, 12f, 4f); circle(12f, 12f, 0.8f); moveTo(15f, 9f); lineTo(20f, 4f); moveTo(17f, 4f); lineTo(20f, 4f); lineTo(20f, 7f) } } }

    // Curated category vocabulary. These are presentation mappings, not user-configurable taxonomy.
    val Shopping by lazy { icon("MyFinHubShopping") { strokePath { moveTo(3f, 5f); lineTo(5f, 5f); lineTo(7f, 15f); lineTo(18f, 15f); lineTo(21f, 8f); lineTo(6f, 8f); moveTo(9f, 19f); circle(9f, 19f, 1f); moveTo(17f, 19f); circle(17f, 19f, 1f) } } }
    val Dining by lazy { icon("MyFinHubDining") { strokePath { moveTo(6f, 3f); lineTo(6f, 10f); moveTo(3.5f, 3f); lineTo(3.5f, 7f); curveTo(3.5f, 9f, 5f, 10f, 6f, 10f); moveTo(8.5f, 3f); lineTo(8.5f, 7f); curveTo(8.5f, 9f, 7f, 10f, 6f, 10f); moveTo(6f, 10f); lineTo(6f, 21f); moveTo(15f, 3f); curveTo(18f, 5f, 18f, 10f, 15f, 12f); lineTo(15f, 21f) } } }
    val Work by lazy { icon("MyFinHubWork") { strokePath { moveTo(4f, 7f); lineTo(20f, 7f); lineTo(20f, 19f); lineTo(4f, 19f); close(); moveTo(9f, 7f); lineTo(9f, 5f); curveTo(9f, 3.9f, 9.9f, 3f, 11f, 3f); lineTo(13f, 3f); curveTo(14.1f, 3f, 15f, 3.9f, 15f, 5f); lineTo(15f, 7f); moveTo(4f, 11f); lineTo(20f, 11f); moveTo(10f, 11f); lineTo(10f, 13f); lineTo(14f, 13f); lineTo(14f, 11f) } } }
    val Transport by lazy { icon("MyFinHubTransport") { strokePath { moveTo(4f, 14f); lineTo(5.5f, 9f); curveTo(6f, 7.3f, 7f, 6f, 9f, 6f); lineTo(15f, 6f); curveTo(17f, 6f, 18f, 7.3f, 18.5f, 9f); lineTo(20f, 14f); lineTo(20f, 18f); lineTo(4f, 18f); close(); moveTo(7f, 18f); circle(7f, 18f, 1.5f); moveTo(17f, 18f); circle(17f, 18f, 1.5f); moveTo(6f, 13f); lineTo(18f, 13f) } } }
    val Bills by lazy { icon("MyFinHubBills") { strokePath { moveTo(6f, 3f); lineTo(18f, 3f); lineTo(18f, 21f); lineTo(15f, 19f); lineTo(12f, 21f); lineTo(9f, 19f); lineTo(6f, 21f); close(); moveTo(9f, 8f); lineTo(15f, 8f); moveTo(9f, 12f); lineTo(15f, 12f); moveTo(9f, 16f); lineTo(13f, 16f) } } }
    val Health by lazy { icon("MyFinHubHealth") { strokePath { circle(12f, 12f, 8f); moveTo(12f, 8f); lineTo(12f, 16f); moveTo(8f, 12f); lineTo(16f, 12f) } } }
    val Entertainment by lazy { icon("MyFinHubEntertainment") { strokePath { circle(12f, 12f, 8f); moveTo(10f, 8f); lineTo(16f, 12f); lineTo(10f, 16f); close() } } }
}

private fun icon(name: String, autoMirror: Boolean = false, content: Builder.() -> Unit): ImageVector = Builder(
    name = name,
    defaultWidth = 24.dp,
    defaultHeight = 24.dp,
    viewportWidth = 24f,
    viewportHeight = 24f,
    autoMirror = autoMirror,
).apply(content).build()

private fun Builder.strokePath(block: PathBuilder.() -> Unit) {
    path(
        fill = null,
        stroke = SolidColor(Color.Black),
        strokeLineWidth = 1.8f,
        strokeLineCap = StrokeCap.Round,
        strokeLineJoin = StrokeJoin.Round,
        pathBuilder = block,
    )
}

private fun PathBuilder.circle(cx: Float, cy: Float, radius: Float) {
    val c = radius * 0.55228475f
    moveTo(cx + radius, cy)
    curveTo(cx + radius, cy + c, cx + c, cy + radius, cx, cy + radius)
    curveTo(cx - c, cy + radius, cx - radius, cy + c, cx - radius, cy)
    curveTo(cx - radius, cy - c, cx - c, cy - radius, cx, cy - radius)
    curveTo(cx + c, cy - radius, cx + radius, cy - c, cx + radius, cy)
    close()
}

private fun PathBuilder.rect(x: Float, y: Float, width: Float, height: Float) {
    moveTo(x, y); lineTo(x + width, y); lineTo(x + width, y + height); lineTo(x, y + height); close()
}
