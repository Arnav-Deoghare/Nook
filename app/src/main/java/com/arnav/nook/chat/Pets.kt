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
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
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
import kotlin.math.roundToInt
import kotlin.random.Random

/*
 * Small pixel pets that wander along the top of the message bar. Each person picks one, and both
 * show on both phones. They are decoration only: no taps, no sounds, nothing to look after. Where
 * they walk is made up on each phone, so the two phones don't show the same steps.
 *
 * The sprites are original and drawn below as text, one character per pixel, facing right:
 *   . clear   K outline   A coat   B markings   C belly   E eye   P nose
 */

/** What a pet can be. The position in the list is what's saved and sent, so only add at the end. */
val PetNames: List<String> = listOf("None", "Cat", "Dog", "Frog", "Slime", "Mushroom", "Ghost", "Dragon")

/** Whether there's a pet to show for either choice. */
fun hasPet(mine: Int, theirs: Int): Boolean = artOf(mine) != null || artOf(theirs) != null

/** Room kept free for the pets above the message bar. */
val PetStripHeight = 34.dp

/** One pixel of a pet, in dp. */
private const val PET_PIXEL = 2

private const val TICK_MS = 125L

private enum class PetFrame { STEP_1, STEP_2, SIT, BLINK, SLEEP }

/** One pet's drawings; [walk] is the body without its legs, which come from [legs1] and [legs2]. */
private class PetArt(
    walk: String, legs1: String, legs2: String, sit: String, sleep: String,
    /** Coat, markings, belly, nose. */
    val colors: LongArray,
    /** The same, for the other person's pet when you both picked this one. */
    val otherColors: LongArray,
    /** Moves in hops: the first step is the crouch and the second the leap. */
    val hops: Boolean = false,
) {
    val step1 = rows(walk) + rows(legs1)
    val step2 = rows(walk) + rows(legs2)
    val sit = rows(sit)
    val sleep = rows(sleep)

    private fun rows(s: String) = if (s.isEmpty()) emptyList() else s.trimIndent().lines()
}

private val CatArt = PetArt(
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
    colors = longArrayOf(0xFF7FD6C2, 0xFF3F9C93, 0xFFE9FFF6, 0xFFF29BB0),
    otherColors = longArrayOf(0xFFF2A0C8, 0xFFB95C93, 0xFFFFF0F8, 0xFFFF6F91),
    hops = true,
)

private val MushroomArt = PetArt(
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

private fun artOf(kind: Int): PetArt? = when (kind) {
    1 -> CatArt
    2 -> DogArt
    3 -> FrogArt
    4 -> SlimeArt
    5 -> MushroomArt
    6 -> GhostArt
    7 -> DragonArt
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

/** How a pet looks right now. [x] and [lift] (height off the ground) are in pet pixels. */
private data class PetPose(val x: Int, val lift: Int, val frame: PetFrame, val right: Boolean, val snore: Int = 0)

/** Decides what one pet does next: stroll a bit, sit and blink, or nap. */
private class PetMind(private val hops: Boolean, private val petWidth: Int, private val startsRight: Boolean) {
    private enum class Doing { WALK, SIT, SLEEP }

    private val random = Random(System.nanoTime() + if (startsRight) 1 else 0)
    private var doing = Doing.SIT
    private var left = random.nextInt(10, 40)
    private var x = -1
    private var right = !startsRight
    private var time = 0

    var pose by mutableStateOf<PetPose?>(null)
        private set

    /** Puts the pet down when the width is first known, and keeps it on screen if that changes. */
    fun place(room: Int) {
        val max = (room - petWidth).coerceAtLeast(0)
        x = if (x < 0) (if (startsRight) max * 4 / 5 else max / 5) else x.coerceAtMost(max)
        show()
    }

    fun tick(room: Int) {
        if (x < 0) return
        time++
        if (--left <= 0) next()
        if (doing == Doing.WALK) {
            val step = if (!hops) 1 else if (time % HOP < HOP_AIR) 2 else 0
            val max = (room - petWidth).coerceAtLeast(0)
            x = (x + if (right) step else -step).coerceIn(0, max)
            if (x == 0) right = true else if (x == max) right = false
        }
        show()
    }

    private fun next() {
        time = 0
        doing = when (random.nextInt(10)) {
            in 0..3 -> Doing.WALK
            in 4..7 -> Doing.SIT
            else -> Doing.SLEEP
        }
        when (doing) {
            Doing.WALK -> {
                right = random.nextBoolean()
                // Whole hops only, so a frog never stops in mid-air.
                left = if (hops) HOP * random.nextInt(2, 7) else random.nextInt(24, 90)
            }
            Doing.SIT -> left = random.nextInt(40, 130)
            Doing.SLEEP -> left = random.nextInt(160, 480)
        }
    }

    private fun show() {
        pose = when (doing) {
            Doing.WALK -> if (hops) {
                val t = time % HOP
                if (t < HOP_AIR) PetPose(x, HOP_LIFT[t], PetFrame.STEP_2, right) else PetPose(x, 0, PetFrame.STEP_1, right)
            } else {
                PetPose(x, 0, if (time / 2 % 2 == 0) PetFrame.STEP_1 else PetFrame.STEP_2, right)
            }
            Doing.SIT -> PetPose(x, 0, if (time % 28 >= 26) PetFrame.BLINK else PetFrame.SIT, right)
            Doing.SLEEP -> PetPose(x, 0, PetFrame.SLEEP, right, snore = 1 + time / 8 % 3)
        }
    }

    private companion object {
        const val HOP = 14
        const val HOP_AIR = 5
        val HOP_LIFT = intArrayOf(1, 3, 4, 3, 1)
    }
}

/**
 * Both pets on the strip above the message bar. [mine] and [theirs] are positions in [PetNames];
 * an unknown one, from a newer Nook, isn't drawn. They stand still while the chat is off screen
 * and when animations are turned off in Android's settings.
 */
@Composable
fun PetStrip(mine: Int, theirs: Int, modifier: Modifier = Modifier) {
    val myPet = rememberPet(mine, isMine = true, recolour = false)
    val theirPet = rememberPet(theirs, isMine = false, recolour = theirs == mine)
    val pets = listOfNotNull(theirPet, myPet)
    if (pets.isEmpty()) return

    val resolver = LocalContext.current.contentResolver
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val pixel = with(LocalDensity.current) { PET_PIXEL.dp.toPx() }.roundToInt().coerceAtLeast(1)
    // How wide the strip is, in pet pixels.
    var room by remember { mutableIntStateOf(0) }
    LaunchedEffect(myPet, theirPet, room) {
        if (room == 0) return@LaunchedEffect
        pets.forEach { it.mind.place(room) }
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            val moving = Settings.Global.getFloat(resolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) != 0f
            while (moving) {
                delay(TICK_MS)
                pets.forEach { it.mind.tick(room) }
            }
        }
    }
    Canvas(
        modifier
            .fillMaxWidth()
            .height(PetStripHeight)
            .onSizeChanged { room = it.width / pixel }
    ) {
        pets.forEach { drawPet(it, pixel) }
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

private class Pet(val sprites: PetSprites, val mind: PetMind)

@Composable
private fun rememberPet(kind: Int, isMine: Boolean, recolour: Boolean): Pet? = remember(kind, recolour) {
    val art = artOf(kind) ?: return@remember null
    val sprites = PetSprites(art, if (recolour) art.otherColors else art.colors)
    Pet(sprites, PetMind(hops = art.hops, petWidth = sprites.width, startsRight = isMine))
}

private fun DrawScope.drawPet(pet: Pet, k: Int) {
    val pose = pet.mind.pose ?: return
    val picture = pet.sprites[pose.frame]
    val left = pose.x * k
    val top = size.height.toInt() - (picture.height + pose.lift) * k
    drawSprite(picture, IntOffset(left, top), k, pose.right)
    if (pose.snore > 0) {
        // A little "z" that drifts up from the sleeper's head.
        val zx = left + (if (pose.right) picture.width - 5 else 2) * k
        val zy = top - (4 + pose.snore) * k
        for ((dx, dy) in SNORE) drawRect(SnoreColor, Offset((zx + dx * k).toFloat(), (zy + dy * k).toFloat()), Size(k.toFloat(), k.toFloat()))
    }
}

/** Draws [picture] with its top left at [at], each of its pixels [k] screen pixels wide, with hard edges. */
private fun DrawScope.drawSprite(picture: ImageBitmap, at: IntOffset, k: Int, right: Boolean) {
    val size = IntSize(picture.width * k, picture.height * k)
    scale(if (right) 1f else -1f, 1f, pivot = Offset(at.x + size.width / 2f, 0f)) {
        drawImage(picture, dstOffset = at, dstSize = size, filterQuality = FilterQuality.None)
    }
}

private val SnoreColor = Color(0xFF9AA3B5)

/** The pixels of a small "z". */
private val SNORE = listOf(0 to 0, 1 to 0, 2 to 0, 3 to 0, 2 to 1, 1 to 2, 0 to 3, 1 to 3, 2 to 3, 3 to 3)
