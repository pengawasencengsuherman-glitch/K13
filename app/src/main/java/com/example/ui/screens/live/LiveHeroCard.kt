package com.example.ui.screens.live

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.core.EngineSnapshot
import com.example.core.FeedSource
import com.example.core.LiveQuote
import com.example.core.MarketSessionClock
import com.example.core.ZfCoreEngine
import com.example.ui.components.StatusPill
import com.example.ui.theme.AmberDim
import com.example.ui.theme.AmberGate
import com.example.ui.theme.BullionGold
import com.example.ui.theme.CarbonSurface
import com.example.ui.theme.ChampagneGold
import com.example.ui.theme.CrimsonSell
import com.example.ui.theme.ElevatedGraphite
import com.example.ui.theme.EmeraldBuy
import com.example.ui.theme.EmeraldDim
import com.example.ui.theme.GoldContainer
import com.example.ui.theme.HairlineBorder
import com.example.ui.theme.InkSecondary
import com.example.ui.theme.InkTertiary
import com.example.ui.theme.MonoFont
import com.example.ui.theme.VoidObsidian
import java.util.Locale

@Composable
internal fun LiveHeroCard(
    snapshot: EngineSnapshot,
    quote: LiveQuote?,
    priceFlashColor: Color,
    stateFg: Color,
    stateBg: Color,
    nowTickMs: Long,
    hasBrokerOffset: Boolean,
    clampedBrokerOffset: Double,
    useMt5Price: Boolean,
    activePriceOffset: Double,
    onTogglePriceMode: () -> Unit
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        color = CarbonSurface,
        border = BorderStroke(1.dp, BullionGold.copy(alpha = 0.34f)),
        tonalElevation = 2.dp
    ) {
        Box(modifier = Modifier.fillMaxWidth()) {
            Image(
                painter = painterResource(id = R.drawable.img_sovereign_hero_1798692052364),
                contentDescription = null,
                contentScale = ContentScale.Crop,
                alpha = 0.72f,
                modifier = Modifier.matchParentSize()
            )
            Box(
                modifier = Modifier
                    .matchParentSize()
                    .background(
                        Brush.horizontalGradient(
                            colors = listOf(
                                VoidObsidian.copy(alpha = 0.88f),
                                CarbonSurface.copy(alpha = 0.70f),
                                CarbonSurface.copy(alpha = 0.38f)
                            )
                        )
                    )
            )
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(16.dp)
            ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = "XAUUSD",
                        style = MaterialTheme.typography.titleMedium,
                        color = ChampagneGold,
                        fontWeight = FontWeight.Bold
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    val isQuoteStale = quote != null && snapshot.staleTickSec > snapshot.maxAllowedStaleTickSec
                    StatusPill(
                        text = when {
                            quote == null -> "OFFLINE"
                            isQuoteStale -> "${quote.source.shortLabel} · BASI ${snapshot.staleTickSec.toInt()}d"
                            else -> quote.source.shortLabel
                        },
                        color = if (quote == null || isQuoteStale) AmberGate else EmeraldBuy,
                        bgColor = if (quote == null || isQuoteStale) AmberDim else EmeraldDim,
                        showDot = true
                    )
                }
                StatusPill(
                    text = snapshot.systemState.shortLabel,
                    color = stateFg,
                    bgColor = stateBg,
                    showDot = true,
                    modifier = Modifier.testTag("system_state_pill")
                )
            }

            Spacer(modifier = Modifier.height(10.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.Bottom
            ) {
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .padding(end = 10.dp)
                ) {
                    Text(
                        text = quote?.let { String.format(Locale.US, "$%.2f", it.mid + activePriceOffset) } ?: "$—.—",
                        style = MaterialTheme.typography.displaySmall.copy(fontFamily = MonoFont),
                        color = priceFlashColor,
                        maxLines = 1
                    )
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        text = quote?.let {
                            val profileNote = if (it.isEstimatedSpread) "est." else it.spreadProfile
                            String.format(
                                Locale.US,
                                "Bid %.2f · Ask %.2f · %dms (%s)",
                                it.bid + activePriceOffset, it.ask + activePriceOffset, it.latencyMs, profileNote
                            )
                        } ?: "Menghubungkan ke Swissquote / Gold-API…",
                        style = MaterialTheme.typography.labelSmall.copy(fontFamily = MonoFont),
                        color = InkSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Column(horizontalAlignment = Alignment.End) {
                    Text(
                        text = "SPREAD",
                        style = MaterialTheme.typography.labelSmall,
                        color = InkTertiary,
                        maxLines = 1,
                        softWrap = false
                    )
                    val spreadPctAtr: Double? = if (
                        quote != null &&
                        quote.spreadPrice.isFinite() &&
                        snapshot.indicators.atrM5.isFinite() &&
                        snapshot.indicators.atrM5 > 0.0
                    ) {
                        (quote.spreadPrice / snapshot.indicators.atrM5) * 100.0
                    } else null
                    val isSpreadOk = spreadPctAtr != null && spreadPctAtr <= ZfCoreEngine.MAX_SPREAD_ATR_RATIO * 100.0
                    Text(
                        text = quote?.let { String.format(Locale.US, "$%.2f", it.spreadPrice) } ?: "—",
                        style = MaterialTheme.typography.titleMedium.copy(fontFamily = MonoFont),
                        color = when {
                            spreadPctAtr == null -> InkTertiary
                            isSpreadOk -> EmeraldBuy
                            else -> CrimsonSell
                        },
                        maxLines = 1,
                        softWrap = false
                    )
                    Text(
                        text = spreadPctAtr?.let { String.format(Locale.US, "%.1f%% ATR_M5", it) } ?: "— ATR_M5",
                        style = MaterialTheme.typography.labelSmall.copy(fontFamily = MonoFont),
                        color = when {
                            spreadPctAtr == null -> InkTertiary
                            isSpreadOk -> InkSecondary
                            else -> CrimsonSell
                        },
                        maxLines = 1,
                        softWrap = false
                    )
                }
            }

            val isPaxgProxy = quote?.source == FeedSource.BINANCE_PAXG || snapshot.confluence.paxgBasisHaircutApplied
            val isEstSpread = quote?.isEstimatedSpread == true
            if (isPaxgProxy || isEstSpread) {
                Spacer(modifier = Modifier.height(8.dp))
                val warningText = when {
                    isPaxgProxy && isEstSpread -> "Proxy PAXG (haircut 0.85×) & spread estimasi — cek harga/spread riil MT5."
                    isPaxgProxy -> "Proxy PAXG (haircut 0.85×) — cek selisih harga vs MT5 sebelum OP."
                    else -> "Spread estimasi (Gold-API) — cek spread riil broker di MT5."
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(8.dp))
                        .background(AmberDim)
                        .padding(horizontal = 10.dp, vertical = 6.dp)
                        .testTag("hero_proxy_warning"),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Warning,
                        contentDescription = null,
                        tint = AmberGate,
                        modifier = Modifier.size(14.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = warningText,
                        style = MaterialTheme.typography.labelSmall,
                        color = AmberGate,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            if (hasBrokerOffset) {
                Spacer(modifier = Modifier.height(8.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = if (useMt5Price) {
                            String.format(Locale.US, "Mode harga: MT5 (%+.2f USD)", clampedBrokerOffset)
                        } else {
                            "Mode harga: SPOT mentah"
                        },
                        style = MaterialTheme.typography.labelSmall.copy(fontFamily = MonoFont),
                        color = if (useMt5Price) BullionGold else InkSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = ElevatedGraphite,
                        border = BorderStroke(1.dp, if (useMt5Price) BullionGold.copy(alpha = 0.6f) else HairlineBorder),
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .clickable { onTogglePriceMode() }
                            .testTag("live_price_mode_toggle")
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 4.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(7.dp))
                                    .background(if (!useMt5Price) GoldContainer else Color.Transparent)
                                    .padding(horizontal = 10.dp, vertical = 6.dp)
                            ) {
                                Text(
                                    text = "SPOT",
                                    style = MaterialTheme.typography.labelSmall.copy(fontFamily = MonoFont),
                                    color = if (!useMt5Price) BullionGold else InkTertiary,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(7.dp))
                                    .background(if (useMt5Price) GoldContainer else Color.Transparent)
                                    .padding(horizontal = 10.dp, vertical = 6.dp)
                            ) {
                                Text(
                                    text = "MT5",
                                    style = MaterialTheme.typography.labelSmall.copy(fontFamily = MonoFont),
                                    color = if (useMt5Price) BullionGold else InkTertiary,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(12.dp))
            HorizontalDivider(color = HairlineBorder)
            Spacer(modifier = Modifier.height(10.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                    Icon(
                        imageVector = Icons.Rounded.Schedule,
                        contentDescription = null,
                        tint = BullionGold,
                        modifier = Modifier.size(14.dp)
                    )
                    Spacer(modifier = Modifier.width(5.dp))
                    Text(
                        text = snapshot.session.label,
                        style = MaterialTheme.typography.labelSmall,
                        color = if (snapshot.session.isTradable) BullionGold else AmberGate,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Text(
                    text = "${MarketSessionClock.formatNyTime(nowTickMs)} ET · ${MarketSessionClock.formatWibTime(nowTickMs)} WIB",
                    style = MaterialTheme.typography.labelSmall.copy(fontFamily = MonoFont),
                    color = InkSecondary,
                    maxLines = 1
                )
            }

            if (snapshot.lastError != null) {
                Spacer(modifier = Modifier.height(8.dp))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(8.dp))
                        .background(AmberDim)
                        .padding(horizontal = 10.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Warning,
                        contentDescription = null,
                        tint = AmberGate,
                        modifier = Modifier.size(14.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = "Failover aktif: ${snapshot.lastError}",
                        style = MaterialTheme.typography.labelSmall,
                        color = AmberGate,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
        }
    }
}
