package com.rudnam.samfran.feature.places.wrapped

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import com.rudnam.samfran.feature.places.R
import java.time.LocalDate

/** The year so far: this one, or in January the one just ended. */
internal fun yearSoFar(today: LocalDate): Int = recapYear(today) ?: today.year

/** The Places tab's way back into the year's recap, all January. */
@Composable
fun WrappedCard(year: Int, photos: List<String>, onOpen: () -> Unit) {
    val shape = RoundedCornerShape(22.dp)
    Row(
        Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(Brush.linearGradient(listOf(Wr.Night, Color(0xFF2A1A10))))
            .clickable(role = Role.Button, onClick = onOpen)
            .padding(start = 20.dp, end = 12.dp, top = 18.dp, bottom = 18.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(stringResource(R.string.wr_card_title, year), style = display(28.sp, Wr.Paper, -0.03f))
            Text(stringResource(R.string.wr_card_body), style = body(14.sp, Wr.Sand).copy(lineHeight = 19.sp))
        }
        // A little fan of the year's photos.
        Box(Modifier.size(104.dp, 84.dp)) {
            val turns = listOf(-9f, 4f, 12f)
            (0 until 3).forEach { i ->
                Box(
                    Modifier
                        .offset(x = (8 + i * 22).dp, y = (10 - i * 3).dp)
                        .rotate(turns[i])
                        .size(50.dp, 62.dp)
                        .shadow(8.dp, RoundedCornerShape(8.dp))
                        .clip(RoundedCornerShape(8.dp))
                        .background(listOf(Color(0xFF3A2A20), Color(0xFF2B3A2E), Color(0xFF3E2B33))[i])
                        .border(3.dp, Wr.Paper, RoundedCornerShape(8.dp)),
                ) {
                    photos.getOrNull(i)?.let { AsyncImage(it, null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize()) }
                }
            }
        }
    }
}
