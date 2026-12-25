package com.homefolio.app.feature.firstrun

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.homefolio.app.ui.components.Hairline
import com.homefolio.app.ui.components.HeroCard
import com.homefolio.app.ui.components.HfColors
import com.homefolio.app.ui.components.HfShape
import com.homefolio.app.ui.components.HfType
import com.homefolio.app.ui.components.ScreenHeader
import com.homefolio.app.ui.components.SectionCard

/**
 * First run: the privacy promise first, then three ways in, each wired to
 * its flow by the shell — sample data, statement import review, or an
 * empty manual portfolio.
 */
@Composable
fun FirstRunScreen(
    onExploreSample: () -> Unit,
    onImportStatement: () -> Unit,
    onStartManually: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(HfColors.Background),
    ) {
        ScreenHeader(
            title = "Homefolio",
            showArchMark = true,
            trailing = {
                Text(
                    text = "Private family ledger",
                    color = HfColors.Secondary,
                    fontFamily = HfType.Body,
                    fontSize = 13.sp,
                )
            },
        )
        Hairline()

        Column(
            modifier = Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = HfShape.PageMargin, vertical = 20.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            HeroCard {
                Text(
                    text = "Your family's wealth, kept at home — on this phone.",
                    color = HfColors.Ivory,
                    fontFamily = HfType.Display,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 32.sp,
                    lineHeight = 38.sp,
                )
                Spacer(Modifier.height(16.dp))
                Text(
                    text = "No account. No server. Your PAN, statements and amounts stay on this device.",
                    color = HfColors.Secondary,
                    fontFamily = HfType.Body,
                    fontSize = 16.sp,
                    lineHeight = 23.sp,
                )
            }

            FirstRunOption(
                icon = Icons.Filled.Search,
                title = "Explore sample data",
                subtitle = "A made-up family portfolio, nothing of yours",
                emphasized = false,
                onClick = onExploreSample,
            )
            FirstRunOption(
                icon = Icons.Filled.Add,
                title = "Import a statement",
                subtitle = "CAMS, KFintech, MFCentral, NSDL or CDSL CAS, read on this phone",
                emphasized = true,
                onClick = onImportStatement,
            )
            FirstRunOption(
                icon = Icons.Filled.Edit,
                title = "Start manually",
                subtitle = "Add holdings yourself, one at a time",
                emphasized = false,
                onClick = onStartManually,
            )

            SectionCard {
                Text(
                    text = "What leaves this phone",
                    color = HfColors.MutedSlate,
                    fontFamily = HfType.Body,
                    fontSize = 14.sp,
                )
                Spacer(Modifier.height(8.dp))
                Text(
                    text = "Nothing personal. Ever.",
                    color = HfColors.Ivory,
                    fontFamily = HfType.Display,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 24.sp,
                )
                Spacer(Modifier.height(10.dp))
                Text(
                    text = "Only public prices from AMFI and NSE, when you allow it. You can see every request.",
                    color = HfColors.Secondary,
                    fontFamily = HfType.Body,
                    fontSize = 15.sp,
                    lineHeight = 22.sp,
                )
            }

            Spacer(Modifier.height(24.dp))
            Text(
                text = "Works fully offline. Backup is coming later, so keep your original statements.",
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp),
                color = HfColors.MutedSlate,
                fontFamily = HfType.Body,
                fontSize = 14.sp,
                lineHeight = 20.sp,
                textAlign = TextAlign.Center,
            )
        }
    }
}

@Composable
private fun FirstRunOption(
    icon: ImageVector,
    title: String,
    subtitle: String,
    emphasized: Boolean,
    onClick: () -> Unit,
) {
    val container = if (emphasized) HfColors.Champagne else HfColors.Raised
    val titleColor = if (emphasized) HfColors.OnChampagne else HfColors.Ivory
    val subtitleColor = if (emphasized) HfColors.OnChampagne else HfColors.Secondary
    Surface(
        onClick = onClick,
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 72.dp)
            .semantics(mergeDescendants = true) {
                contentDescription = "$title. $subtitle"
            },
        shape = RoundedCornerShape(HfShape.CardRadius),
        color = container,
        border = if (emphasized) {
            null
        } else {
            BorderStroke(1.dp, HfColors.Hairline)
        },
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 20.dp, vertical = 18.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = titleColor,
                modifier = Modifier.size(24.dp),
            )
            Spacer(Modifier.width(16.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    color = titleColor,
                    fontFamily = HfType.Body,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 17.sp,
                )
                Spacer(Modifier.height(4.dp))
                // Subtitles wrap in full; never ellipsised like the Stitch mock.
                Text(
                    text = subtitle,
                    color = subtitleColor,
                    fontFamily = HfType.Body,
                    fontSize = 14.sp,
                    lineHeight = 20.sp,
                )
            }
            Spacer(Modifier.width(12.dp))
            Icon(
                imageVector = Icons.Filled.KeyboardArrowRight,
                contentDescription = null,
                tint = if (emphasized) HfColors.OnChampagne else HfColors.MutedSlate,
                modifier = Modifier.size(24.dp),
            )
        }
    }
}
