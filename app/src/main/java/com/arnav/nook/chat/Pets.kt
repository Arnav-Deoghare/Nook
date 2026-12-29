package com.arnav.nook.chat

import android.graphics.Bitmap
import android.provider.Settings
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.delay
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.random.Random

/*
 * Small pixel pets that live along the top of the message bar. Each person picks one, and both show
 * on both phones. They stroll, nap and each have a trick of their own; they notice new messages, and
 * eat the little mushrooms that the mushroom leaves behind. There's nothing to tap or look after.
 * What they do is made up on each phone, so the two phones don't show the same steps.
 *
 * The sprites are original and drawn below as text, one character per pixel, facing right:
 *   . clear   K outline   A coat   B markings   C belly   E eye   P nose
 */

/** What a pet can be. The position in the list is what's saved and sent, so only add at the end. */
val PetNames: List<String> = listOf(
    "None", "Cat", "Dog", "Frog", "Slime", "Mushroom", "Ghost", "Dragon",
    "Bunny", "Penguin", "Axolotl", "Robot",
    "Panda", "Koala", "Cloud",
)

/** Whether there's a pet to show for either choice. */
fun hasPet(mine: Int, theirs: Int): Boolean = artOf(mine) != null || artOf(theirs) != null

/** Room kept free for the pets above the message bar. */
val PetStripHeight = 34.dp

/** One pixel of a pet, in dp. */
private const val PET_PIXEL = 2

private const val TICK_MS = 125L

private enum class PetFrame { STEP_1, STEP_2, SIT, BLINK, SLEEP, EXTRA }

/** What a pet does now and then that no other pet does; see [PetMind.trick]. */
private enum class PetTrick { POUNCE, DIG, TONGUE, SPLIT, SPORES, FADE, FIRE, BINKY, SLIDE, BUBBLES, BEEP, ROLL, CLIMB, RAIN }

/** One pet's drawings; [walk] is the body without its legs, which come from [legs1] and [legs2]. */
private class PetArt(
    val trick: PetTrick,
    walk: String, legs1: String, legs2: String, sit: String, sleep: String,
    /** Coat, markings, belly, nose. */
    val colors: LongArray,
    /** The same, for the other person's pet when you both picked this one. */
    val otherColors: LongArray,
    /** Moves in hops: the first step is the crouch and the second the leap. */
    val hops: Boolean = false,
    /** One more drawing that only its trick needs: the slime's little one, the penguin on its belly, the panda rolled up. */
    extra: String? = null,
) {
    val step1 = rows(walk) + rows(legs1)
    val step2 = rows(walk) + rows(legs2)
    val sit = rows(sit)
    val sleep = rows(sleep)
    val extra = rows(extra ?: sit)

    private fun rows(s: String) = if (s.isEmpty()) emptyList() else s.trimIndent().lines()
}

private val CatArt = PetArt(
    trick = PetTrick.POUNCE,
    walk = """
        ..........KK...KK.
        .KK.......KAK.KAK.
        KAAK......KAAKAAK.
        KAK.......KAAAAAK.
        KAK.......KAEAAEK.
        KAAKKKKKKKKAAAPAK.
        .KAABAABAAAACCCK..
        ..KAABAABAAAKKK...
        ..KAAAAAAAAAK.....
        ..KACCCCCCAAK.....
    """,
    legs1 = """
        ..KAKKKKKKKAK.....
        ..KAK.....KAK.....
        ..KKK.....KKK.....
    """,
    legs2 = """
        ..KAAKKKKKAAK.....
        ...KAK...KAK......
        ...KKK...KKK......
    """,
    sit = """
        ....KK...KK...
        ....KAK.KAK...
        ....KAAKAAK...
        ....KAAAAAK...
        ....KAEAAEK...
        ....KAAAPAK...
        .....KCCCK....
        ....KAACCK....
        KK..KBACCAK...
        KAK.KAACCAK...
        KAK.KBACCAK...
        KAAKKAACCAK...
        .KAAKAKAKAK...
        ..KKKKKKKKK...
    """,
    sleep = """
        .....KKKKKKKK...KK
        ...KKABAABAKAKKKAK
        ..KAABAABAKAAAAAAK
        .KAAAAAAAAKAKKAKKK
        .KAAAAAAAAKAAAAPAK
        KAKKKKKKKKAKCCCCK.
        KAAAAAAAAAAAKKKK..
        .KKKKKKKKKKKK.....
    """,
    colors = longArrayOf(0xFFF2A24B, 0xFFC9702B, 0xFFFFE9C7, 0xFFE8798A),
    otherColors = longArrayOf(0xFF9AA3B5, 0xFF69718A, 0xFFF0F2F7, 0xFFE8798A),
)

private val DogArt = PetArt(
    trick = PetTrick.DIG,
    walk = """
        ...........KKKKK..
        .K........KBAAAAK.
        KAK......KBBAEAAKK
        KAK......KBBAAAAPK
        .KAK.....KBBACCCCK
        ..KAKKKKKKKKACKKK.
        ..KAAAAABBAAAK....
        ..KAAAABBBAAAK....
        ..KAAAAABAAAAK....
        ..KACCCCCCCAAK....
    """,
    legs1 = """
        ..KAKKKKKKKKAK....
        ..KAK......KAK....
        ..KKK......KKK....
    """,
    legs2 = """
        ..KAAKKKKKKAAK....
        ...KAK....KAK.....
        ...KKK....KKK.....
    """,
    sit = """
        .....KKKKK....
        ....KBAAAAK...
        ...KBBAEAAKK..
        ...KBBAAAAPK..
        ...KBBACCCCK..
        ....KKACKKK...
        ....KAACCK....
        ...KAAACCK....
        K..KAAACCAK...
        AK.KBAACCAK...
        KAKKBBACCAK...
        .KAKBAACCAK...
        ..KKAAKAKAK...
        ...KKKKKKKK...
    """,
    sleep = """
        ....KKKKKK..KKKK..
        ..KKAAABBAKKAAAAK.
        .KAAAABBBAKBBAAAAK
        .KAAAAABAAKBBKKAPK
        .KAAAAAAAAKBBACCCK
        KAKKKKKKKKAKKCCCK.
        KAAAAAAAAAAAAKKK..
        .KKKKKKKKKKKKK....
    """,
    colors = longArrayOf(0xFFD9A066, 0xFF8A5A33, 0xFFFFF1DC, 0xFF3A2A2A),
    otherColors = longArrayOf(0xFFEDE6DA, 0xFF5B5560, 0xFFFFFFFF, 0xFF3A2A2A),
)

private val FrogArt = PetArt(
    trick = PetTrick.TONGUE,
    walk = """
        ........KKK.KKK.
        .......KCEKKCEK.
        .......KCCAACCK.
        ....KKKAAAAAAAAK
        ..KKABAAAAAAAAAK
        .KAAAABAACKKKKK.
    """,
    legs1 = """
        .KAKKAAACCCCCK..
        KAAAAKAACCCCK...
        KAAAAAKKAKKAK...
        .KKKKKKKKKKKKK..
    """,
    legs2 = """
        KAAKAAAACCCCCK..
        KAKKKAAACCCKAAK.
        KAK..KKKKKK.KKK.
        KK..............
    """,
    sit = """
        ........KKK.KKK.
        .......KCEKKCEK.
        .......KCCAACCK.
        ....KKKAAAAAAAAK
        ..KKABAAAAAAAAAK
        .KAAAABAACKKKKK.
        .KAKKAAACCCCCK..
        KAAAAKAACCCCK...
        KAAAAAKKAKKAK...
        .KKKKKKKKKKKKK..
    """,
    sleep = """
        ........KKK.KKK.
        ....KKKKAAAKAAAK
        ..KKABAAKKKAKKKK
        .KAAAABAAAAAAAAK
        .KAKKAAAACKKKKK.
        KAAAAKAACCCCCK..
        KAAAAAKKAKKAK...
        .KKKKKKKKKKKKK..
    """,
    colors = longArrayOf(0xFF63B84E, 0xFF3C8A3A, 0xFFEAF5B5, 0xFF2C5A2C),
    otherColors = longArrayOf(0xFF4FA9C9, 0xFF2F7696, 0xFFE2F6F5, 0xFF1F4F66),
    hops = true,
)

private val SlimeArt = PetArt(
    trick = PetTrick.SPLIT,
    walk = "",
    legs1 = """
        .....KKKK.....
        ...KKACCAKK...
        ..KAACCAAAAK..
        ..KAAAAAAAAK..
        .KAAAAEAAEAAK.
        .KAAAAEAAEAAK.
        .KAAAPAAAAPAK.
        .KBAAAAKKAABK.
        .KBBBBBBBBBBK.
        ..KKKKKKKKKK..
    """,
    legs2 = """
        .....KKKK.....
        ....KACCAK....
        ...KAACAAAK...
        ...KAAAAAAK...
        ..KAAAEAAEAK..
        ..KAAAEAAEAK..
        ..KAAPAAAAPK..
        ..KAAAAKKAAK..
        ..KBAAAAAABK..
        ...KBBBBBBK...
        ....KKKKKK....
    """,
    sit = """
        .....KKKK.....
        ...KKACCAKK...
        ..KAACCAAAAK..
        ..KAAAAAAAAK..
        .KAAAAEAAEAAK.
        .KAAAAEAAEAAK.
        .KAAAPAAAAPAK.
        .KBAAAAKKAABK.
        .KBBBBBBBBBBK.
        ..KKKKKKKKKK..
    """,
    sleep = """
        ....KKKKKK....
        ..KKACCAAAKK..
        .KAAAAAAAAAAK.
        .KAAAKKAAKKAK.
        KAAAPAAAAAAPAK
        KBBBBBBBBBBBBK
        .KKKKKKKKKKKK.
    """,
    extra = """
        ..KKK..
        .KACAK.
        KAEAEAK
        KBBBBBK
        .KKKKK.
    """,
    colors = longArrayOf(0xFF7FD6C2, 0xFF3F9C93, 0xFFE9FFF6, 0xFFF29BB0),
    otherColors = longArrayOf(0xFFF2A0C8, 0xFFB95C93, 0xFFFFF0F8, 0xFFFF6F91),
    hops = true,
)

private val MushroomArt = PetArt(
    trick = PetTrick.SPORES,
    walk = """
        ....KKKKKK....
        ..KKAACCAAKK..
        .KACCACCAAAAK.
        KAACCAAAACCAAK
        KAAAAAAAACCAAK
        KBBBBBBBBBBBBK
        .KKKCCCCCCKKK.
        ...KCECCECK...
        ...KCECCECK...
        ...KPCCCCPK...
    """,
    legs1 = """
        ...KCCCCCCK...
        ...KCKKKKCK...
        ...KKK..KKK...
    """,
    legs2 = """
        ...KCCCCCCK...
        ...KKCKKCKK...
        ....KKKKKK....
    """,
    sit = """
        ....KKKKKK....
        ..KKAACCAAKK..
        .KACCACCAAAAK.
        KAACCAAAACCAAK
        KAAAAAAAACCAAK
        KBBBBBBBBBBBBK
        .KKKCCCCCCKKK.
        ...KCECCECK...
        ...KCECCECK...
        ...KPCCCCPK...
        ...KCCCCCCK...
        ...KKKKKKKK...
    """,
    sleep = """
        ....KKKKKK....
        ..KKAACCAAKK..
        .KACCACCAAAAK.
        KAACCAAAACCAAK
        KBBBBBBBBBBBBK
        .KKCCCCCCCCKK.
        ..KCKKCCKKCK..
        ..KCPCCCCPCK..
        ...KKKKKKKK...
    """,
    colors = longArrayOf(0xFFE0524F, 0xFFA8323C, 0xFFFFF0DC, 0xFFF29BA0),
    otherColors = longArrayOf(0xFF7E7BE0, 0xFF4F4AA8, 0xFFFFF0DC, 0xFFF29BA0),
)

/** The ghost never touches the ground: its drawings have clear rows below it. */
private val GhostArt = PetArt(
    trick = PetTrick.FADE,
    walk = """
        ....KKKKKK....
        ..KKAAAAAAKK..
        .KAAAAAAAAAAK.
        .KAAAAEAAEAAK.
        .KAAAAEAAEAAK.
        KAAAAPAAAAPAAK
        KAAAAAAKKAAAAK
        .KAAAAAAAAAAK.
        .KBAAAAAAAAAK.
    """,
    legs1 = """
        .KBBAABBAABBK.
        .KBKKBBKKBBKK.
        ..K..KK..KK...
        ..............
    """,
    legs2 = """
        .KBAABBAABBAK.
        .KKBBKKBBKKBK.
        ...KK..KK..K..
        ..............
        ..............
    """,
    sit = """
        ....KKKKKK....
        ..KKAAAAAAKK..
        .KAAAAAAAAAAK.
        .KAAAAEAAEAAK.
        .KAAAAEAAEAAK.
        KAAAAPAAAAPAAK
        KAAAAAAKKAAAAK
        .KAAAAAAAAAAK.
        .KBAAAAAAAAAK.
        .KBBAABBAABBK.
        .KBKKBBKKBBKK.
        ..K..KK..KK...
        ..............
    """,
    sleep = """
        ....KKKKKK....
        ..KKAAAAAAKK..
        .KAAAAAAAAAAK.
        .KAAAKKAAKKAK.
        KAAAPAAAAAAPAK
        KAAAAAAAAAAAAK
        KBBAABBAABBAAK
        .KKBBKKBBKKBK.
        ...KK..KK..K..
    """,
    colors = longArrayOf(0xFFECEBFA, 0xFFB4B2DB, 0xFFFFFFFF, 0xFFF2A3BD),
    otherColors = longArrayOf(0xFFFFE3B8, 0xFFE0AE6B, 0xFFFFFFFF, 0xFFF08A7A),
)

private val DragonArt = PetArt(
    trick = PetTrick.FIRE,
    walk = """
        ...........K.K....
        ..........KCKCK...
        ..........KAAAAKK.
        .K.......KBAAEAAAK
        KAK...KK.KBAAEAAPK
        KAK..KBBKKAAACCCCK
        KBAK.KBBBKAAKKKKK.
        .KAAKKBBKAAAK.....
        ..KAAAKKAAAAK.....
        ...KAAAACCCAK.....
    """,
    legs1 = """
        ...KAKKKKKKAK.....
        ...KAK....KAK.....
        ...KKK....KKK.....
    """,
    legs2 = """
        ...KAAKKKKAAK.....
        ....KAK..KAK......
        ....KKK..KKK......
    """,
    sit = """
        ......K.K.....
        .....KCKCK....
        .....KAAAAKK..
        ....KBAAEAAAK.
        ....KBAAEAAPK.
        .KK.KAAACCCCK.
        KBBKKAAKKKKK..
        KBBBKAACCK....
        .KBBAAACCAK...
        ..KKAAACCAK...
        K..KAAACCAK...
        AKKAAAACCAK...
        KAAKAAKAKAK...
        .KKKKKKKKKK...
    """,
    sleep = """
        ............K.K...
        ....KKK....KCKCKK.
        ..KKBBBKK.KAAAAAAK
        .KAABBBAAKKAAAAAAK
        .KAAABAAAAKAKKAAPK
        KAAAAAAAAAKACCCCCK
        KAAKKKKKKKKKKKKKK.
        KBAAAAAAAAAAK.....
        .KKKKKKKKKKK......
    """,
    colors = longArrayOf(0xFFB07BE0, 0xFF7443A8, 0xFFFFE08A, 0xFFFF9A5C),
    otherColors = longArrayOf(0xFFE8735A, 0xFFA83E3A, 0xFFFFE9B0, 0xFFFFC04D),
)

private val BunnyArt = PetArt(
    trick = PetTrick.BINKY,
    walk = "",
    legs1 = """
        .......KK.KK..
        ......KAPKAPK.
        ......KAPKAPK.
        ......KAPKAPK.
        .....KAAAAAAK.
        .....KAAAAAAAK
        .....KAAEAAEAK
        ..KKKKAAEAAEAK
        .KAAAAKAAPPAAK
        KCAAAAAKKKKKK.
        KCAAAAAACCAK..
        .KBAAAABACCK..
        ..KKKKKKKKKK..
    """,
    legs2 = """
        .....KK.KK....
        ....KAPKAPK...
        .....KAPKAPKK.
        ......KAAAAAAK
        ......KAAEAAEK
        ..KKKKKAAEAAEK
        .KAAAAAAAAPPAK
        KCAAAAAAKKKKK.
        .KBAAAACCCAK..
        .KAABAAKKKAAK.
        KAAKKKK..KKK..
        KKK...........
    """,
    sit = """
        .......KK.KK..
        ......KAPKAPK.
        ......KAPKAPK.
        ......KAPKAPK.
        .....KAAAAAAK.
        .....KAAAAAAAK
        .....KAAEAAEAK
        ..KKKKAAEAAEAK
        .KAAAAKAAPPAAK
        KCAAAAAKKKKKK.
        KCAAAAAACCAK..
        .KBAAAABACCK..
        ..KKKKKKKKKK..
    """,
    sleep = """
        ....KKKKKKKK..
        ..KKPPPAAAAAK.
        .KAAKKKAAAAAAK
        KCAAAAAAKKAAKK
        KCAAAABAAAPPAK
        .KBAABBACCCCK.
        ..KKKKKKKKKK..
    """,
    colors = longArrayOf(0xFFF1E4DA, 0xFFC4A898, 0xFFFFFFFF, 0xFFF29BB0),
    otherColors = longArrayOf(0xFFB99A86, 0xFF7F6455, 0xFFF6EADF, 0xFFF29BB0),
    hops = true,
)

private val PenguinArt = PetArt(
    trick = PetTrick.SLIDE,
    walk = """
        ....KKKK....
        ...KAAAAK...
        ..KAAAAAAK..
        ..KAACCACK..
        ..KAECCECK..
        ..KAECCECK..
        ..KACCPPCK..
        ..KAACCCCK..
        .KAACCCCCAK.
        .KBACCCCCBK.
        .KBACCCCCBK.
        ..KAACCCAK..
    """,
    legs1 = """
        ..KPPKKKPPK.
    """,
    legs2 = """
        ...KPPKPPK..
    """,
    sit = """
        ....KKKK....
        ...KAAAAK...
        ..KAAAAAAK..
        ..KAACCACK..
        ..KAECCECK..
        ..KAECCECK..
        ..KACCPPCK..
        ..KAACCCCK..
        .KAACCCCCAK.
        .KBACCCCCBK.
        .KBACCCCCBK.
        ..KAACCCAK..
        ..KPPKKPPK..
    """,
    sleep = """
        ....KKKK....
        ..KKAAAAKK..
        ..KAAAAAAK..
        ..KACKKCKK..
        .KAACCPPCAK.
        .KBACCCCCBK.
        .KBACCCCCBK.
        ..KPPKKPPK..
    """,
    extra = """
        ..........KKKK....
        ..KKKKKKKKAAAAK...
        PKAAAAAAAAACECCK..
        PKAABBBBAAACECCPP.
        PKCAABBBCCCCCCCK..
        ..KCCCCCCCCCCCK...
        ...KKKKKKKKKKK....
    """,
    colors = longArrayOf(0xFF4A6088, 0xFF31425F, 0xFFFFFFFF, 0xFFFFA63D),
    otherColors = longArrayOf(0xFF6E5A8F, 0xFF4B3B68, 0xFFFFFFFF, 0xFFFF8A7A),
)

private val AxolotlArt = PetArt(
    trick = PetTrick.BUBBLES,
    walk = """
        .........B.B..B.B.
        ..........BKKKKB..
        .........BKAAAAKB.
        ..K......KAAAAAAK.
        .KAK.....KAEAAEAK.
        KAAK.KKKKKAEAAEAK.
        KBAAKAAAAKPAKKAPK.
        .KBAAAAAAAKCCCCK..
        ..KKAAAAAAAKKKK...
        ...KACCCCAAK......
    """,
    legs1 = """
        ...KAKKKKAAK......
        ...KKK...KKK......
    """,
    legs2 = """
        ...KAAKKKAK.......
        ....KKK.KKK.......
    """,
    sit = """
        .........B.B..B.B.
        ..........BKKKKB..
        .........BKAAAAKB.
        ..K......KAAAAAAK.
        .KAK.....KAEAAEAK.
        KAAK.KKKKKAEAAEAK.
        KBAAKAAAAKPAKKAPK.
        .KBAAAAAAAKCCCCK..
        ..KKAAAAAAAKKKK...
        ...KACCCCAAK......
        ...KKKKKKKKK......
    """,
    sleep = """
        .........B.B..B.B.
        ..KKKK....BKKKKB..
        .KAAAAKKKBKAAAAKB.
        KAAAAAAAAKAAAAAAK.
        KBAAAAAAAKAKKAKKK.
        .KKAACCCAKPAAAAPK.
        ...KKKKKKKKKKKKK..
    """,
    colors = longArrayOf(0xFFF7A8C4, 0xFFD9608F, 0xFFFFE0EA, 0xFFFF7FA0),
    otherColors = longArrayOf(0xFF8FB4F0, 0xFF4F78C9, 0xFFE3EEFF, 0xFFF29BB0),
)

private val RobotArt = PetArt(
    trick = PetTrick.BEEP,
    walk = """
        ......PP......
        ......KK......
        ...KKKKKKKK...
        ..KAAAAAAAAK..
        ..KACCCCCCAK..
        ..KACECCECAK..
        .KBACECCECABK.
        ..KACCCCCCAK..
        ..KAAAAAAAAK..
        ...KKKKKKKK...
        ..KABPBAABAK..
        ..KAAAAAAAAK..
    """,
    legs1 = """
        ...KBKKKKBK...
        ...KKK..KKK...
    """,
    legs2 = """
        ...KKBKKBKK...
        ....KKKKKK....
    """,
    sit = """
        ......PP......
        ......KK......
        ...KKKKKKKK...
        ..KAAAAAAAAK..
        ..KACCCCCCAK..
        ..KACECCECAK..
        .KBACECCECABK.
        ..KACCCCCCAK..
        ..KAAAAAAAAK..
        ...KKKKKKKK...
        ..KABPBAABAK..
        ..KAAAAAAAAK..
        ..KBBKKKKBBK..
        ..KKKKKKKKKK..
    """,
    sleep = """
        ...KKKKKKKK...
        ..KAAAAAAAAK..
        ..KABBBBBBAK..
        ..KABKKBKKAK..
        ..KABBBBBBAK..
        ..KAAAAAAAAK..
        ..KBBKKKKBBK..
        ..KKKKKKKKKK..
    """,
    colors = longArrayOf(0xFFB4C2D3, 0xFF73849B, 0xFF9CF2E0, 0xFFFF6B6B),
    otherColors = longArrayOf(0xFFE8C46A, 0xFFA98232, 0xFFBFE6FF, 0xFFFF6B6B),
)

private val PandaArt = PetArt(
    trick = PetTrick.ROLL,
    walk = """
        .........KK..KK.
        ........KBBKKBBK
        ........KBAAAABK
        ..KKKKKKKAAAAAAK
        .KAAAABBKABBABBK
        KAAAAABBKABEABEK
        KAAAAABBKAAAPAAK
        KAAAAABBBKAAAAK.
        .KAAAABBBBKKKK..
        .KBBAABBBBK.....
    """,
    legs1 = """
        .KBBKKKKBBK.....
        .KKKK..KKKK.....
    """,
    legs2 = """
        .KKBBKKBBKK.....
        ..KKKK.KKKK.....
    """,
    sit = """
        ...KK....KK...
        ..KBBKKKKBBK..
        ..KBAAAAAABK..
        ..KAAAAAAAAK..
        ..KABBAABBAK..
        ..KABEAAEBAK..
        ..KAAAPPAAAK..
        ...KAAAAAAK...
        ..KBBBBBBBBK..
        .KBBAAAAAABBK.
        .KBBAAAAAABBK.
        .KBBAAAAAABBK.
        ..KBBBAABBBK..
        ..KKKKKKKKKK..
    """,
    sleep = """
        ..KKKKKK..KK.KK.
        .KAAAABBKKBBKBBK
        KAAAAABBKAAAAAAK
        KAAAAABBKABBABBK
        KAAAAABBKAAAPAAK
        KBBAABBBKKAAAAK.
        KBBBKBBBBKKKKK..
        .KKKKKKKKK......
    """,
    extra = """
        ....KKKK....
        ..KKBBAAKK..
        .KBBBAAAABK.
        .KBBAAAABBK.
        KAAAAAAABBAK
        KAAABBAAAAAK
        KAABBBAAAABK
        KABBAAAAABBK
        .KAAAAAABBK.
        .KBBAAAABBK.
        ..KKBAAAKK..
        ....KKKK....
    """,
    colors = longArrayOf(0xFFF7F4EF, 0xFF4F4A5C, 0xFFFFFFFF, 0xFFF29BB0),
    otherColors = longArrayOf(0xFFF6E3D0, 0xFFA4553A, 0xFFFFFFFF, 0xFFF29BB0),
)

private val KoalaArt = PetArt(
    trick = PetTrick.CLIMB,
    walk = """
        .........KKK..KKK.
        ........KAPAKKAPAK
        ........KAPAAAAPAK
        ..KKKKKKKAEAAAAEAK
        .KAAAAAAKAEAKKAEAK
        KAAAAAAAKAAAKKAAAK
        KAAAAAAAAKCAAAACK.
        KBAAAAAAAAKKKKKK..
        .KBACCCCAAK.......
    """,
    legs1 = """
        .KBAKKKKAAK.......
        .KKKK..KKKK.......
    """,
    legs2 = """
        .KKBAKKAAKK.......
        ..KKKK.KKKK.......
    """,
    sit = """
        .KKK......KKK.
        KAPAKKKKKKAPAK
        KAPPAAAAAAPPAK
        .KAAAAAAAAAAK.
        ..KAEAKKAEAK..
        ..KAEAKKAEAK..
        ..KAAAKKAAAK..
        ..KCAAAAAACK..
        ...KKAAAAKK...
        ..KAACCCCAAK..
        .KBAACCCCAABK.
        .KBAACCCCAABK.
        ..KBBKCCKBBK..
        ..KKKKKKKKKK..
    """,
    sleep = """
        .........KKK..KKK.
        ..KKKKKKKAPAKKAPAK
        .KAAAAAAKAPAAAAPAK
        KAAAAAAAKAAAAAAAAK
        KAAAAAAAKAKKAAKKAK
        KBACCCAAKAAAKKAAAK
        .KKKKKKKKKKKKKKKK.
    """,
    colors = longArrayOf(0xFFAAB0C0, 0xFF737A8E, 0xFFF3F2F7, 0xFFF2A3BD),
    otherColors = longArrayOf(0xFFC9A58A, 0xFF8F6A52, 0xFFFFF3E6, 0xFFF2A3BD),
)

/** The cloud floats: like the ghost's, its drawings have clear rows below it. */
private val CloudArt = PetArt(
    trick = PetTrick.RAIN,
    walk = """
        ......KKKK........
        ....KKAAAAKKK.....
        ...KAAAAAAAAAK....
        .KKAAAAAAAAAAKKK..
        KAAAAAEAAEAAAAAAK.
        KAAAAAEAAEAAAAAAK.
        KBAAAPAAAAPAAAAABK
        KBBAAAAKKAAAAAABBK
        .KBBBBBBBBBBBBBBK.
        ..KKKKKKKKKKKKKK..
    """,
    legs1 = """
        ..................
        ..................
        ..................
    """,
    legs2 = """
        ..................
        ..................
        ..................
        ..................
    """,
    sit = """
        ......KKKK........
        ....KKAAAAKKK.....
        ...KAAAAAAAAAK....
        .KKAAAAAAAAAAKKK..
        KAAAAAEAAEAAAAAAK.
        KAAAAAEAAEAAAAAAK.
        KBAAAPAAAAPAAAAABK
        KBBAAAAKKAAAAAABBK
        .KBBBBBBBBBBBBBBK.
        ..KKKKKKKKKKKKKK..
        ..................
        ..................
        ..................
    """,
    sleep = """
        ......KKKK........
        ....KKAAAAKKK.....
        .KKAAAAAAAAAAKKK..
        KAAAAKKAAKKAAAAAK.
        KBAAPAAAAAAPAAAABK
        KBBAAAAAAAAAAAABBK
        .KBBBBBBBBBBBBBBK.
        ..KKKKKKKKKKKKKK..
        ..................
    """,
    colors = longArrayOf(0xFFF4F7FF, 0xFFBFCDE8, 0xFFFFFFFF, 0xFFF7A8C4),
    otherColors = longArrayOf(0xFFFFD9E2, 0xFFE59DB9, 0xFFFFFFFF, 0xFFFF8FA8),
)

private fun artOf(kind: Int): PetArt? = when (kind) {
    1 -> CatArt
    2 -> DogArt
    3 -> FrogArt
    4 -> SlimeArt
    5 -> MushroomArt
    6 -> GhostArt
    7 -> DragonArt
    8 -> BunnyArt
    9 -> PenguinArt
    10 -> AxolotlArt
    11 -> RobotArt
    12 -> PandaArt
    13 -> KoalaArt
    14 -> CloudArt
    else -> null
}

/** A pet's drawings as tiny pictures, one screen pixel per drawn pixel; they're scaled up when shown. */
private class PetSprites(art: PetArt, colors: LongArray) {
    private val frames: Map<PetFrame, ImageBitmap> = mapOf(
        PetFrame.STEP_1 to picture(art.step1, colors),
        PetFrame.STEP_2 to picture(art.step2, colors),
        PetFrame.SIT to picture(art.sit, colors),
        PetFrame.BLINK to picture(art.sit, colors, eyesShut = true),
        PetFrame.SLEEP to picture(art.sleep, colors),
        PetFrame.EXTRA to picture(art.extra, colors),
    )

    operator fun get(frame: PetFrame): ImageBitmap = frames.getValue(frame)

    /** Every drawing fits in this many pixels across. */
    val width = frames.values.maxOf { it.width }

    private fun picture(rows: List<String>, colors: LongArray, eyesShut: Boolean = false): ImageBitmap {
        val w = rows.maxOf { it.length }
        val px = IntArray(w * rows.size)
        for ((y, row) in rows.withIndex()) for ((x, c) in row.withIndex()) {
            px[y * w + x] = when (c) {
                'K' -> OUTLINE
                'A' -> colors[0]
                'B' -> colors[1]
                'C' -> colors[2]
                'P' -> colors[3]
                'E' -> when {
                    !eyesShut -> OUTLINE
                    // Tall eyes close to their lower half; small ones just fade.
                    rows.getOrNull(y + 1)?.getOrNull(x) == 'E' -> if (row[x - 1] == 'C') colors[2] else colors[0]
                    rows.getOrNull(y - 1)?.getOrNull(x) == 'E' -> OUTLINE
                    else -> colors[1]
                }
                else -> 0L
            }.toInt()
        }
        return Bitmap.createBitmap(px, w, rows.size, Bitmap.Config.ARGB_8888).asImageBitmap()
    }

    private companion object {
        const val OUTLINE = 0xFF2B2233
    }
}

/** Small things around the pets, drawn like them. Letters are colours, see [stampColor]. */
private enum class Stamp(art: String) {
    HEART(".R.R.|RWRRR|RRRRR|.RRR.|..R.."),
    ALERT("YY|YY|YY|..|YY"),
    SNORE("GGGG|..G.|.G..|GGGG"),
    NOTE("..BB|..B.|..B.|BBB.|BB.."),
    BUBBLE(".LL.|LW.L|L..L|.LL."),
    BUBBLE_SMALL(".L.|L.L|.L."),
    FLAME_HOT("YYY|YWW|YYY"),
    FLAME("OYO|YYO|OO."),
    FLAME_END(".R|RO"),
    SMOKE("G.|.G"),
    SPARKLE(".Y.|YWY|.Y."),
    DUST("NN|.N"),
    CRUMB("C"),
    SNOW("W"),
    TONGUE("P"),
    FLY("W.W|.G."),
    BUTTERFLY("V...V|VVGVV|.VGV.|V...V"),
    BUTTERFLY_SHUT("..V..|..GV.|..GV.|..V.."),
    BONE("W....W|WWWWWW|W....W"),
    MUSHLET(".RRR.|RWRRW|RRRRR|.CCC.|.CEC."),
    /** A mini mushroom after the dragon's fire. */
    TOASTED(".NNN.|NCNNC|NNNNN|.OOO.|.OEO."),
    BAMBOO("SS|.S|SS|.S|.S|SS|.S"),
    DROP("L|L"),
    SPROUT(".S.|SS."),
    FLOWER(".V.|VYV|.V.|.S.|SS."),
    RAINBOW("....RRRRRRR....|..RROOOOOOORR..|.ROOYYYYYYYOOR.|ROYYSSSSSSSYYOR|ROYSBBBBBBBSYOR|OYSB.......BSYO"),
    TREE(
        "...SSSTSS....|.SSSSSSSSTS..|SSTSSSSSSSSS.|SSSSSTSSSSTSS|.SSSSSSSSSSS.|..TSSSNSSST..|" +
            "......NN.....|".repeat(13) + ".....NNNN....",
    ),
    ;

    val rows = art.split('|')
    val width get() = rows[0].length
    val picture by lazy {
        val px = IntArray(width * rows.size) { stampColor(rows[it / width][it % width]) }
        Bitmap.createBitmap(px, width, rows.size, Bitmap.Config.ARGB_8888).asImageBitmap()
    }
}

private fun stampColor(c: Char): Int = when (c) {
    'R' -> 0xFFF0506E
    'W' -> 0xFFFFFFFF
    'Y' -> 0xFFFFD84D
    'O' -> 0xFFFF9238
    'G' -> 0xFF9AA3B5
    'B' -> 0xFF7FB8FF
    'L' -> 0xFFA9DDF7
    'V' -> 0xFFC79BFF
    'N' -> 0xFF9C6B43
    'C' -> 0xFFFFE9C7
    'P' -> 0xFFFF7F9E
    'S' -> 0xFF62BD5C
    'T' -> 0xFF3F9148
    'E' -> 0xFF2B2233
    else -> 0L
}.toInt()

/** How a pet looks right now. [x] and [lift] (height off the ground) are in pet pixels. */
private data class PetPose(val pet: Pet, val x: Int, val lift: Int, val frame: PetFrame, val right: Boolean, val alpha: Float = 1f)

/** A [stamp] with its left edge at [x] and its lowest row [up] pixels above the ground. */
private data class Placed(val stamp: Stamp, val x: Int, val up: Int)

/** Everything on the strip. It is only drawn again when this changes, so resting pets cost nothing. */
private data class PetScene(val ground: List<Placed> = emptyList(), val pets: List<PetPose> = emptyList(), val air: List<Placed> = emptyList())

/** Something in the air for a moment: it shows [looks] one after the other over its [life], in ticks. */
private class Puff(val looks: List<Stamp>, var x: Float, var up: Float, val vx: Float, val vy: Float, val life: Int) {
    var age = 0
}

/** A mini mushroom growing on the strip, centred on [x]. */
private class Mushlet(val x: Int) {
    var age = 0
    var toasted = false
}

private class Pet(val art: PetArt, val sprites: PetSprites, val startsRight: Boolean) {
    val mind = PetMind(this)
}

/** The strip and all that's on it. Everything moves in [tick], eight times a second. */
private class PetWorld(val pets: List<Pet>) {
    val random = Random(System.nanoTime())
    val mushlets = mutableListOf<Mushlet>()
    private val puffs = mutableListOf<Puff>()
    private val props = mutableListOf<Placed>()
    private val scenery = mutableListOf<Placed>()
    private var untilFriendly = 200

    /** How wide the strip is, in pet pixels. */
    var room = 0
        private set
    var scene by mutableStateOf(PetScene())
        private set

    /** Puts the pets down when the width is first known, and keeps them on screen if that changes. */
    fun resize(width: Int) {
        room = width
        mushlets.removeAll { it.x > width - 3 }
        pets.forEach { it.mind.place(this) }
        show()
    }

    fun tick() {
        props.clear()
        scenery.clear()
        puffs.forEach { it.age++; it.x += it.vx; it.up += it.vy }
        puffs.removeAll { it.age >= it.life }
        mushlets.forEach { it.age++ }
        mushlets.removeAll { it.age > MUSHLET_LIFE }
        pets.forEach { it.mind.tick(this) }
        meet()
        show()
    }

    /** A message came in: everyone wakes up and hops. */
    fun messageArrived() = pets.forEach { it.mind.cheer(this, Stamp.ALERT) }

    /** You sent a message: your own pet is pleased, or theirs if you have none. */
    fun messageSent() {
        (pets.firstOrNull { it.startsRight } ?: pets.firstOrNull())?.mind?.cheer(this, Stamp.HEART)
    }

    /** Two pets that bump into each other sometimes stop to say hello. */
    private fun meet() {
        if (untilFriendly > 0) untilFriendly--
        val (a, b) = pets.map { it.mind }.takeIf { it.size == 2 } ?: return
        if (untilFriendly > 0 || !a.idle || !b.idle || abs(a.middle - b.middle) !in 12..22) return
        untilFriendly = 400
        if (random.nextInt(3) == 0) return
        a.greet(this, b)
        b.greet(this, a)
    }

    fun puff(looks: List<Stamp>, x: Int, up: Int, vx: Float = 0f, vy: Float = 0f, life: Int) {
        puffs += Puff(looks, x.toFloat(), up.toFloat(), vx, vy, life)
    }

    fun puff(look: Stamp, x: Int, up: Int, vx: Float = 0f, vy: Float = 0f, life: Int) = puff(listOf(look), x, up, vx, vy, life)

    /** Shows [stamp] for this tick only. */
    fun prop(stamp: Stamp, x: Int, up: Int) {
        props += Placed(stamp, x, up)
    }

    /** Like [prop], but behind the pets, and hidden where it's below the ground. */
    fun backdrop(stamp: Stamp, x: Int, up: Int) {
        scenery += Placed(stamp, x, up)
    }

    fun plant(x: Int) {
        if (x !in 3..room - 4 || mushlets.size >= MAX_MUSHLETS || mushlets.any { abs(it.x - x) < 7 }) return
        mushlets += Mushlet(x)
    }

    private fun show() {
        scene = PetScene(
            // They grow out of the ground, and sink back if nobody eats them.
            ground = scenery + mushlets.map {
                val hidden = maxOf(4 - it.age / 2, it.age - MUSHLET_LIFE + 4, 0)
                Placed(if (it.toasted) Stamp.TOASTED else Stamp.MUSHLET, it.x - 2, -hidden)
            },
            pets = pets.flatMap { it.mind.poses() },
            air = props + puffs.map { Placed(it.looks[it.age * it.looks.size / it.life], it.x.roundToInt(), it.up.roundToInt()) },
        )
    }

    private companion object {
        const val MAX_MUSHLETS = 6
        /** A minute and a half. */
        const val MUSHLET_LIFE = 720
    }
}

/** Decides what one pet does next: stroll, rest, nap, do its trick, or go and eat a mini mushroom. */
private class PetMind(private val pet: Pet) {
    private enum class Doing { WALK, REST, SLEEP, TRICK, FETCH, EAT, CHEER }

    private val hops = pet.art.hops
    private val width = pet.sprites.width
    private var doing = Doing.REST
    /** Ticks left of, and since the start of, what it's doing. */
    private var left = 24
    private var time = 0
    private var x = -1
    private var right = !pet.startsRight
    private var lift = 0
    private var frame = PetFrame.SIT
    private var alpha = 1f
    private var food: Mushlet? = null
    /** The slime's little one, while it's out. */
    private var little: PetPose? = null

    val middle get() = x + width / 2
    /** Not in the middle of something, so it can be interrupted. */
    val idle get() = doing == Doing.WALK || doing == Doing.REST
    private val nose get() = if (right) x + width - 1 else x
    private val ahead get() = if (right) 1 else -1

    fun poses(): List<PetPose> =
        if (x < 0) emptyList() else listOfNotNull(little, PetPose(pet, x, lift, frame, right != turned, alpha))

    fun place(w: PetWorld) {
        val max = (w.room - width).coerceAtLeast(0)
        x = if (x < 0) (if (pet.startsRight) max * 4 / 5 else max / 5) else x.coerceAtMost(max)
    }

    fun tick(w: PetWorld) {
        if (x < 0) return
        time++
        if (--left <= 0) next(w)
        lift = 0
        alpha = 1f
        little = null
        turned = false
        when (doing) {
            Doing.WALK -> {
                stroll(w)
                if (pet.art.trick == PetTrick.SPORES && time % 20 == 0) w.plant(if (right) x - 2 else x + width + 1)
            }
            Doing.REST -> rest(w)
            Doing.SLEEP -> {
                frame = PetFrame.SLEEP
                val height = pet.sprites[frame].height
                if (time % 24 == 1) w.puff(Stamp.SNORE, if (right) x + pet.sprites[frame].width - 5 else x + 2, height, vy = 0.2f, life = 18)
            }
            Doing.TRICK -> trick(w)
            Doing.FETCH -> fetch(w)
            Doing.EAT -> eat(w)
            Doing.CHEER -> {
                frame = if (hops) PetFrame.STEP_2 else PetFrame.SIT
                lift = JUMP.getOrElse(time % JUMP.size) { 0 }
                if (lift == 0) frame = PetFrame.SIT
            }
        }
    }

    private fun start(what: Doing, ticks: Int) {
        doing = what
        left = ticks
        time = 0
    }

    private fun next(w: PetWorld) {
        val r = w.random
        val snack = w.mushlets.filter { it.age > 16 }.minByOrNull { abs(it.x - middle) }
        if (snack != null && pet.art.trick != PetTrick.SPORES && r.nextInt(10) < 6) {
            food = snack
            start(Doing.FETCH, 400)
            return
        }
        when (r.nextInt(100)) {
            in 0..34 -> {
                right = r.nextBoolean()
                // Whole hops only, so nobody stops in mid-air.
                start(Doing.WALK, if (hops) HOP * r.nextInt(2, 7) else r.nextInt(24, 90))
            }
            in 35..61 -> start(Doing.REST, r.nextInt(40, 110))
            in 62..73 -> start(Doing.SLEEP, r.nextInt(160, 480))
            else -> startTrick(w)
        }
    }

    fun cheer(w: PetWorld, over: Stamp) {
        if (x < 0) return
        start(Doing.CHEER, 2 * JUMP.size)
        val top = pet.sprites[PetFrame.SIT].height
        w.puff(over, x + pet.sprites[PetFrame.SIT].width / 2 - over.width / 2, top + 1, vy = if (over == Stamp.HEART) 0.7f else 0.2f, life = 14)
    }

    fun greet(w: PetWorld, other: PetMind) {
        right = other.middle > middle
        start(Doing.REST, 40)
        w.puff(Stamp.HEART, middle - 2, pet.sprites[PetFrame.SIT].height, vy = 0.5f, life = 16)
    }

    // ---------------------------------------------------------------- moving about

    /** One tick of walking or hopping. True if it ran into the end of the strip. */
    private fun step(w: PetWorld): Boolean {
        val pace: Int
        if (hops) {
            val t = time % HOP
            pace = if (t < HOP_AIR) 2 else 0
            lift = if (t < HOP_AIR) HOP_LIFT[t] else 0
            frame = if (t < HOP_AIR) PetFrame.STEP_2 else PetFrame.STEP_1
        } else {
            pace = 1
            frame = if (time / 2 % 2 == 0) PetFrame.STEP_1 else PetFrame.STEP_2
        }
        return move(w, pace)
    }

    private fun move(w: PetWorld, pace: Int): Boolean {
        val max = (w.room - width).coerceAtLeast(0)
        x = (x + pace * ahead).coerceIn(0, max)
        return if (right) x == max else x == 0
    }

    private fun stroll(w: PetWorld) {
        if (step(w)) right = !right
    }

    /** Sits and blinks, and now and then looks round, stretches or bounces. */
    private fun rest(w: PetWorld) {
        frame = if (time % 28 >= 26) PetFrame.BLINK else PetFrame.SIT
        if (time % 32 == 0) when (w.random.nextInt(4)) {
            0 -> right = !right
            1 -> fidgetUntil = time + 8
        }
        if (time < fidgetUntil) frame = PetFrame.STEP_1 else if (time % 64 == 40) lift = 1
        if (left <= 1) fidgetUntil = 0
    }
    private var fidgetUntil = 0

    // ---------------------------------------------------------------- mini mushrooms

    private fun fetch(w: PetWorld) {
        val f = food
        if (f == null || f !in w.mushlets) {
            left = 0
            return
        }
        // Mid-hop it can't turn round.
        if (!hops || time % HOP == 0) right = f.x > middle
        step(w)
        if (lift == 0 && f.x in x - 2..x + width + 1) start(Doing.EAT, 24)
    }

    private fun eat(w: PetWorld) {
        frame = if (time / 2 % 2 == 0) PetFrame.SIT else PetFrame.BLINK
        val f = food
        if (time < 14) {
            if (time % 3 == 0 && f != null) w.puff(Stamp.CRUMB, f.x, 3, vx = w.random.nextInt(-1, 2) * 0.6f, vy = 0.5f, life = 4)
        } else if (f != null) {
            // Someone else may have got to it first.
            if (w.mushlets.remove(f)) w.puff(Stamp.HEART, middle - 2, pet.sprites[PetFrame.SIT].height, vy = 0.5f, life = 14)
            food = null
        }
    }

    // ---------------------------------------------------------------- tricks

    private fun startTrick(w: PetWorld) {
        val ticks = when (pet.art.trick) {
            PetTrick.POUNCE -> 44
            PetTrick.DIG -> 56
            PetTrick.TONGUE -> 34
            PetTrick.SPLIT -> 60
            PetTrick.SPORES -> 24
            PetTrick.FADE -> 48
            PetTrick.FIRE -> 34
            PetTrick.BINKY -> 40
            PetTrick.SLIDE -> 36
            PetTrick.BUBBLES -> 60
            PetTrick.BEEP -> 56
            PetTrick.ROLL -> 70
            PetTrick.CLIMB -> 84
            PetTrick.RAIN -> 72
        }
        // Face the side with more room, for whatever happens in front.
        right = middle < w.room / 2
        start(Doing.TRICK, ticks)
    }

    private fun trick(w: PetWorld) {
        val t = time
        val r = w.random
        when (pet.art.trick) {
            // A butterfly flutters by; the cat crouches, leaps at it and misses.
            PetTrick.POUNCE -> {
                val wing = if (t / 2 % 2 == 0) Stamp.BUTTERFLY else Stamp.BUTTERFLY_SHUT
                frame = if (t < 20) PetFrame.SIT else PetFrame.STEP_1
                if (t in 26..31) {
                    lift = LEAP[t - 26]
                    frame = PetFrame.STEP_2
                    move(w, 3)
                }
                if (t < 26) butterflyX = nose + ahead * 9
                val up = 6 + t / 3 % 3 + if (t > 28) (t - 28) * 2 else 0
                if (t < 40) w.prop(wing, butterflyX - 2 + if (t > 28) (t - 28) * ahead else 0, up)
            }
            // Digs, and finds a bone.
            PetTrick.DIG -> if (t < 30) {
                frame = if (t % 2 == 0) PetFrame.STEP_1 else PetFrame.STEP_2
                if (t % 2 == 0) w.puff(Stamp.DUST, if (right) x else x + width - 2, 1, vx = -ahead * r.nextInt(1, 4) * 0.6f, vy = 1f, life = 6)
            } else {
                frame = if (t % 14 >= 12) PetFrame.BLINK else PetFrame.SIT
                w.prop(Stamp.BONE, if (right) nose - 2 else nose - 4, if (t < 33) (t - 30) * 2 else 0)
                if (t == 36) w.puff(Stamp.HEART, middle - 2, 14, vy = 0.5f, life = 14)
            }
            // A fly buzzes past, and is gone.
            PetTrick.TONGUE -> {
                frame = PetFrame.SIT
                val reach = 10
                if (t < 20) w.prop(Stamp.FLY, nose + ahead * reach - 1 + t % 3 - 1, 6 + t / 2 % 2)
                if (t in 18..22) {
                    val out = if (t < 21) reach else reach / 2
                    for (i in 1..out) w.prop(Stamp.TONGUE, nose + ahead * i, 4 + i * 3 / reach)
                }
                if (t in 23..27) frame = PetFrame.BLINK
            }
            // A little slime hops out for a look round, and back in.
            PetTrick.SPLIT -> {
                frame = if (t % 28 >= 26) PetFrame.BLINK else PetFrame.SIT
                if (t < 4 || t > 56) lift = 1
                val away = if (t < 30) t / 2 else (60 - t) / 2
                val hop = LITTLE_LIFT[t % LITTLE_LIFT.size]
                val from = if (right) x + 7 + away else x - away
                little = PetPose(pet, from.coerceIn(0, (w.room - 7).coerceAtLeast(0)), hop, PetFrame.EXTRA, if (t < 30) right else !right)
            }
            // Shakes, and mini mushrooms come up on both sides.
            PetTrick.SPORES -> {
                frame = if (t % 2 == 0) PetFrame.STEP_1 else PetFrame.STEP_2
                if (t % 3 == 0) w.puff(Stamp.CRUMB, x + r.nextInt(width), 10, vx = r.nextInt(-2, 3) * 0.5f, vy = -0.6f, life = 10)
                if (t == 14) {
                    w.plant(x - 4)
                    w.plant(x + width + 3)
                }
            }
            // Fades away, and turns up somewhere else.
            PetTrick.FADE -> {
                frame = PetFrame.SIT
                lift = t / 4 % 2
                alpha = (abs(t - 24) / 16f).coerceIn(0.08f, 1f)
                if (t == 24) {
                    x = r.nextInt((w.room - width).coerceAtLeast(0) + 1)
                    right = r.nextBoolean()
                }
            }
            // Breathes fire. Mini mushrooms get toasted, and whoever sits in front gets a fright.
            PetTrick.FIRE -> {
                frame = if (t < 8) PetFrame.BLINK else PetFrame.STEP_1
                if (t in 8..24) {
                    val start = if (right) nose else nose - 2
                    w.puff(FIRE, start, 5 + r.nextInt(2), vx = ahead * (1.8f + r.nextFloat()), vy = r.nextFloat() * 0.5f - 0.2f, life = 8)
                    val reach = if (right) nose..nose + 16 else nose - 16..nose
                    if (t > 12) w.mushlets.forEach { if (it.x in reach) it.toasted = true }
                    if (t == 14) w.pets.map { it.mind }.filter { it !== this && it.middle in reach && it.doing != Doing.CHEER }
                        .forEach { it.cheer(w, Stamp.ALERT) }
                }
                if (t == 28) w.puff(Stamp.SMOKE, nose, 7, vy = 0.5f, life = 6)
            }
            // Big happy leaps, turning round in the air.
            PetTrick.BINKY -> {
                val leap = t % 13
                lift = LEAP.getOrElse(leap) { 0 }
                frame = if (lift > 0) PetFrame.STEP_2 else PetFrame.SIT
                if (leap == 3) right = !right
                if (leap == 1) w.puff(Stamp.SPARKLE, x + r.nextInt(width), 8 + r.nextInt(6), vy = 0.3f, life = 7)
            }
            // Off on its belly.
            PetTrick.SLIDE -> if (t < 5) {
                frame = PetFrame.STEP_1
            } else {
                frame = PetFrame.EXTRA
                val pace = if (t < 24) 3 else if (t < 30) 1 else 0
                if (move(w, pace)) right = !right
                if (pace > 1) w.puff(Stamp.SNOW, if (right) x else x + width, r.nextInt(1, 4), vx = -ahead * 0.5f, vy = 0.4f, life = 5)
            }
            PetTrick.BUBBLES -> {
                frame = if (t % 12 < 3) PetFrame.BLINK else PetFrame.SIT
                if (t % 9 == 3) {
                    val size = if (r.nextBoolean()) Stamp.BUBBLE else Stamp.BUBBLE_SMALL
                    w.puff(size, nose + ahead, 5, vx = ahead * r.nextFloat() * 0.6f, vy = 0.4f + r.nextFloat() * 0.3f, life = r.nextInt(16, 28))
                }
            }
            // Plays a tune and dances to it.
            PetTrick.BEEP -> {
                frame = if (t / 3 % 2 == 0) PetFrame.STEP_1 else PetFrame.STEP_2
                if (t % 12 == 0) right = !right
                if (t % 9 == 1) w.puff(Stamp.NOTE, middle + r.nextInt(-7, 5), 13, vx = r.nextFloat() - 0.5f, vy = 0.4f, life = 14)
            }
            // Munches some bamboo, then rolls off in a ball.
            PetTrick.ROLL -> if (t < 32) {
                frame = if (t / 2 % 2 == 0) PetFrame.SIT else PetFrame.BLINK
                val eaten = t / 5
                w.prop(Stamp.BAMBOO, if (right) nose - 3 else nose + 2, 2 - eaten)
                if (t % 5 == 0) w.puff(Stamp.CRUMB, nose - ahead * 3, 6, vx = ahead * 0.6f, vy = -0.8f, life = 6)
            } else if (t < 62) {
                frame = PetFrame.EXTRA
                turned = t / 2 % 2 == 0
                lift = t / 2 % 2
                if (move(w, 2)) right = !right
            } else {
                frame = PetFrame.SIT
                if (t == 62) w.puff(Stamp.SPARKLE, middle - 1, 14, vy = 0.3f, life = 7)
            }
            // A tree comes up behind it; it climbs a little way, has a snooze, and slides down again.
            PetTrick.CLIMB -> {
                val sunk = maxOf(20 - t * 2, (t - 72) * 2, 0)
                w.backdrop(Stamp.TREE, x + 1, -sunk)
                lift = when {
                    t < 14 -> 0
                    t < 24 -> (t - 12) / 3
                    t < 64 -> 4
                    else -> (68 - t).coerceAtLeast(0)
                }
                frame = if (t in 30..60 || t % 28 >= 26) PetFrame.BLINK else PetFrame.SIT
                if (t == 32 || t == 46) w.puff(Stamp.SNORE, x + 11, 15, vx = 0.1f, vy = 0.2f, life = 14)
            }
            // Rains, and a flower comes up; then the sun comes out and there's a rainbow.
            PetTrick.RAIN -> {
                frame = if (t < 34) PetFrame.BLINK else PetFrame.SIT
                lift = if (t < 3) t else if (t < 40) 3 else (43 - t).coerceAtLeast(0)
                if (t in 5..32) w.puff(Stamp.DROP, x + r.nextInt(3, width - 3), 4, vy = -1f, life = 4)
                if (t == 22) w.puff(listOf(Stamp.SPROUT, Stamp.FLOWER, Stamp.FLOWER, Stamp.FLOWER, Stamp.FLOWER), x + if (right) 2 else width - 5, 0, life = 80)
                if (t > 40) {
                    val sunk = maxOf(46 - t, t - 66, 0)
                    w.backdrop(Stamp.RAINBOW, if (right) x + width - 3 else x - 12, -sunk)
                }
            }
        }
    }
    private var butterflyX = 0
    /** Drawn the other way round from where it's heading, which makes a ball look like it's rolling. */
    private var turned = false

    private companion object {
        const val HOP = 14
        const val HOP_AIR = 5
        val HOP_LIFT = intArrayOf(1, 3, 4, 3, 1)
        val JUMP = intArrayOf(0, 2, 3, 2, 0, 0, 0)
        val LEAP = intArrayOf(2, 4, 6, 6, 4, 2)
        val LITTLE_LIFT = intArrayOf(0, 2, 3, 2, 0, 0)
        val FIRE = listOf(Stamp.FLAME_HOT, Stamp.FLAME, Stamp.FLAME, Stamp.FLAME_END)
    }
}

/**
 * Both pets on the strip above the message bar. [mine] and [theirs] are positions in [PetNames];
 * an unknown one, from a newer Nook, isn't drawn. They cheer when [receivedAt] or [sentAt], the times
 * of the latest messages each way, moves on; [ready] is false until those are loaded. They stand
 * still while the chat is off screen and when animations are turned off in Android's settings.
 */
@Composable
fun PetStrip(mine: Int, theirs: Int, ready: Boolean, receivedAt: Long, sentAt: Long, modifier: Modifier = Modifier) {
    val world = remember(mine, theirs) {
        PetWorld(listOfNotNull(petOf(theirs, isMine = false, recolour = theirs == mine), petOf(mine, isMine = true, recolour = false)))
    }
    if (world.pets.isEmpty()) return

    val resolver = LocalContext.current.contentResolver
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val pixel = with(LocalDensity.current) { PET_PIXEL.dp.toPx() }.roundToInt().coerceAtLeast(1)
    var room by remember { mutableIntStateOf(0) }
    LaunchedEffect(world, room) {
        if (room == 0) return@LaunchedEffect
        world.resize(room)
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            val moving = Settings.Global.getFloat(resolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) != 0f
            while (moving) {
                delay(TICK_MS)
                world.tick()
            }
        }
    }
    // The times when the chat opened are old news; a deleted message moves them back, which isn't news either.
    var known by remember { mutableStateOf<Pair<Long, Long>?>(null) }
    LaunchedEffect(ready, receivedAt, sentAt) {
        if (!ready) return@LaunchedEffect
        val before = known
        known = maxOf(receivedAt, before?.first ?: 0L) to maxOf(sentAt, before?.second ?: 0L)
        if (before == null) return@LaunchedEffect
        if (receivedAt > before.first) world.messageArrived()
        if (sentAt > before.second) world.messageSent()
    }
    Canvas(
        modifier
            .fillMaxWidth()
            .height(PetStripHeight)
            .onSizeChanged { room = it.width / pixel }
    ) {
        val scene = world.scene
        // Mini mushrooms still in the ground stay hidden behind the message bar.
        clipRect(top = -size.height) { scene.ground.forEach { drawStamp(it, pixel) } }
        for (p in scene.pets) {
            val picture = p.pet.sprites[p.frame]
            drawSprite(picture, IntOffset(p.x * pixel, size.height.toInt() - (picture.height + p.lift) * pixel), pixel, p.right, p.alpha)
        }
        // Hearts and the like may drift up over the messages for a moment.
        scene.air.forEach { drawStamp(it, pixel) }
    }
}

/** One pet standing still, for the choice in Settings. */
@Composable
fun PetPicture(kind: Int, modifier: Modifier = Modifier) {
    val pet = remember(kind) { artOf(kind)?.let { PetSprites(it, it.colors) } }
    Canvas(modifier) {
        if (pet == null) return@Canvas
        val picture = pet[PetFrame.SIT]
        val k = PET_PIXEL.dp.toPx().roundToInt().coerceAtLeast(1)
        val left = (size.width - picture.width * k) / 2
        drawSprite(picture, IntOffset(left.roundToInt(), (size.height - picture.height * k).roundToInt()), k, right = true)
    }
}

private fun petOf(kind: Int, isMine: Boolean, recolour: Boolean): Pet? {
    val art = artOf(kind) ?: return null
    return Pet(art, PetSprites(art, if (recolour) art.otherColors else art.colors), startsRight = isMine)
}

private fun DrawScope.drawStamp(p: Placed, k: Int) {
    val picture = p.stamp.picture
    drawSprite(picture, IntOffset(p.x * k, size.height.toInt() - (picture.height + p.up) * k), k, right = true)
}

/** Draws [picture] with its top left at [at], each of its pixels [k] screen pixels wide, with hard edges. */
private fun DrawScope.drawSprite(picture: ImageBitmap, at: IntOffset, k: Int, right: Boolean, alpha: Float = 1f) {
    val size = IntSize(picture.width * k, picture.height * k)
    scale(if (right) 1f else -1f, 1f, pivot = Offset(at.x + size.width / 2f, 0f)) {
        drawImage(picture, dstOffset = at, dstSize = size, alpha = alpha, filterQuality = FilterQuality.None)
    }
}
