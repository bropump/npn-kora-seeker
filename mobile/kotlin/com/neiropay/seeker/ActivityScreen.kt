package com.neiropay.seeker

import androidx.compose.ui.res.stringResource

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private enum class ActivityKind { Payment, Quote }

private data class ActivityEntry(
    val key: String,
    val kind: ActivityKind,
    val row: Earnings.EventRow
)

private fun activityEntries(snapshot: Earnings.AnalyticsSnapshot, filterIndex: Int): List<ActivityEntry> {
    fun payments() = snapshot.payments.map { ActivityEntry("p-${it.signature}", ActivityKind.Payment, it) }
    fun quotes() = snapshot.quotes.map { ActivityEntry("q-${it.id}", ActivityKind.Quote, it) }
    return when (filterIndex) {
        1 -> payments()
        2 -> quotes()
        else -> (payments() + quotes()).sortedWith(
            compareByDescending<ActivityEntry> { it.row.timestampMs }.thenByDescending { it.row.id }
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ActivityTab(state: MainScreenState, callbacks: MainScreenCallbacks) {
    val npn = LocalNpnColors.current
    val snap = state.analyticsSnapshot
    var filterIndex by remember { mutableIntStateOf(0) }

    val totalPayments = snap?.totalPayments ?: 0
    val payments24h = snap?.payments24h ?: 0
    val totalQuotes = snap?.totalQuotes ?: 0
    val quotes24h = snap?.quotes24h ?: 0
    val hourlyQuotes = snap?.hourlyQuotes ?: IntArray(24)
    val hourlyPayments = snap?.hourlyPayments ?: IntArray(24)

    val entries = remember(snap, filterIndex) {
        if (snap == null) emptyList() else activityEntries(snap, filterIndex)
    }

    PullToRefreshBox(
        isRefreshing = state.refreshingActivity,
        onRefresh = callbacks::onRefreshActivity,
        modifier = Modifier.fillMaxSize()
    ) {
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
        // 1. 2x2 Equal-Height KPI Grid
        item(key = "kpi-row-1") {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(IntrinsicSize.Min),
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                ActivityKpiTile(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight(),
                    containerColor = npn.neiroTileContainer,
                    label = stringResource(R.string.ui_payments),
                    value = totalPayments.toString(),
                    subLabel = if (payments24h > 0) stringResource(R.string.ui_in_24h, payments24h) else stringResource(R.string.ui_0_in_24h),
                    icon = {
                        Box(
                            modifier = Modifier
                                .size(32.dp)
                                .clip(CircleShape)
                                .background(npn.neiroIconBg),
                            contentAlignment = Alignment.Center
                        ) {
                            Image(
                                painter = painterResource(R.drawable.neiro_coin),
                                contentDescription = null,
                                modifier = Modifier
                                    .size(24.dp)
                                    .clip(CircleShape)
                            )
                        }
                    }
                )
                ActivityKpiTile(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight(),
                    containerColor = npn.solTileContainer,
                    label = stringResource(R.string.ui_quotes),
                    value = totalQuotes.toString(),
                    subLabel = if (quotes24h > 0) stringResource(R.string.ui_in_24h, quotes24h) else stringResource(R.string.ui_0_in_24h),
                    icon = {
                        Box(
                            modifier = Modifier
                                .size(32.dp)
                                .clip(CircleShape)
                                .background(npn.solIconBg),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                painter = painterResource(R.drawable.ms_bolt),
                                contentDescription = null,
                                tint = npn.solIconFg,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }
                )
            }
        }

        // 2. 24-Hour Activity Chart Card
        if (payments24h > 0 || quotes24h > 0) item(key = "chart") {
            Surface(
                shape = RoundedCornerShape(28.dp),
                color = MaterialTheme.colorScheme.surfaceContainerLow
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(18.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    androidx.compose.foundation.layout.FlowRow(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = stringResource(R.string.ui_last_24_hours),
                            style = MaterialTheme.typography.titleMedium,
                            modifier = Modifier.semantics { heading() }
                        )
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Surface(
                                shape = CircleShape,
                                color = MaterialTheme.colorScheme.primary.copy(alpha = 0.16f),
                                contentColor = MaterialTheme.colorScheme.primary
                            ) {
                                Text(
                                    text = stringResource(R.string.ui_quotes),
                                    style = MaterialTheme.typography.labelSmall,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                                )
                            }
                            Surface(
                                shape = CircleShape,
                                color = npn.neiroIconBg,
                                contentColor = npn.neiroIconFg
                            ) {
                                Text(
                                    text = stringResource(R.string.ui_payments),
                                    style = MaterialTheme.typography.labelSmall,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                                )
                            }
                        }
                    }

                    HourlyBarChart(
                        hourlyQuotes = hourlyQuotes,
                        hourlyPayments = hourlyPayments,
                        quoteBarColor = MaterialTheme.colorScheme.primary.copy(alpha = if (npn.isDark) 0.36f else 0.28f),
                        paymentBarColor = if (npn.isDark) npn.heroAccent else MaterialTheme.colorScheme.primary,
                        emptyStubColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                        gridLineColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = stringResource(R.string.ui_24h_ago),
                            style = MaterialTheme.typography.labelSmall.tabular(),
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Text(
                            text = "12h",
                            style = MaterialTheme.typography.labelSmall.tabular(),
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Text(
                            text = stringResource(R.string.ui_now),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }

        // 3. Filter Segmented Row
        item(key = "filters") {
            val filters = listOf(stringResource(R.string.ui_recent), stringResource(R.string.ui_payments), stringResource(R.string.ui_quotes))
            SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                filters.forEachIndexed { index, label ->
                    SegmentedButton(
                        selected = filterIndex == index,
                        onClick = { filterIndex = index },
                        shape = SegmentedButtonDefaults.itemShape(index, filters.size),
                        icon = {},
                        label = { Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis) }
                    )
                }
            }
        }

        // 4. Empty State or History Items
        if (entries.isEmpty()) {
            item(key = "empty") {
                Surface(
                    shape = RoundedCornerShape(24.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerLow
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 36.dp, horizontal = 20.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = when (filterIndex) {
                                1 -> stringResource(R.string.ui_no_payments_yet)
                                2 -> stringResource(R.string.ui_no_quotes_yet)
                                else -> stringResource(R.string.ui_no_quotes_or_payments_yet)
                            },
                            style = MaterialTheme.typography.bodyLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        } else {
            items(items = entries, key = { it.key }) { entry ->
                ActivityRowCard(
                    entry = entry,
                    onOpenTx = callbacks::onOpenTx,
                    onCopySignature = callbacks::onCopySignature
                )
            }
        }

        item(key = "bottom-space") {
            Spacer(Modifier.height(6.dp))
        }
        }
    }
}

@Composable
private fun ActivityKpiTile(
    modifier: Modifier,
    containerColor: Color,
    label: String,
    value: String,
    subLabel: String,
    icon: (@Composable () -> Unit)? = null
) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(24.dp),
        color = containerColor
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(16.dp),
            verticalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = label, modifier = Modifier.weight(1f),
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                if (icon != null) icon()
            }

            Spacer(Modifier.height(10.dp))

            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = value,
                    style = MaterialTheme.typography.headlineSmall.tabular().copy(
                        fontWeight = FontWeight.Bold,
                        fontSize = 22.sp
                    ),
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = subLabel,
                    style = MaterialTheme.typography.bodySmall.tabular(),
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

@Composable
private fun HourlyBarChart(
    hourlyQuotes: IntArray,
    hourlyPayments: IntArray,
    quoteBarColor: Color,
    paymentBarColor: Color,
    emptyStubColor: Color,
    gridLineColor: Color
) {
    val buckets = 24
    val maxVal = remember(hourlyQuotes, hourlyPayments) {
        var m = 1
        for (i in 0 until buckets) {
            val c = if (i < hourlyQuotes.size) hourlyQuotes[i] else 0
            val p = if (i < hourlyPayments.size) hourlyPayments[i] else 0
            if (c > m) m = c
            if (p > m) m = p
        }
        m
    }

    Canvas(
        modifier = Modifier
            .fillMaxWidth()
            .height(112.dp)
    ) {
        val w = size.width
        val h = size.height
        val topPad = 4.dp.toPx()
        val usableH = (h - topPad).coerceAtLeast(1f)
        val gap = 4.dp.toPx()
        val barW = ((w - gap * (buckets - 1)) / buckets).coerceAtLeast(2f)
        val radius = CornerRadius(barW / 2f, barW / 2f)
        val minStub = 3.dp.toPx()

        // Subtle mid and base lines
        drawLine(
            color = gridLineColor,
            start = Offset(0f, topPad + usableH * 0.5f),
            end = Offset(w, topPad + usableH * 0.5f),
            strokeWidth = 1.dp.toPx()
        )
        drawLine(
            color = gridLineColor,
            start = Offset(0f, h - 0.5f),
            end = Offset(w, h - 0.5f),
            strokeWidth = 1.dp.toPx()
        )

        for (i in 0 until buckets) {
            val x = i * (barW + gap)
            val quotes = if (i < hourlyQuotes.size) hourlyQuotes[i].coerceAtLeast(0) else 0
            val paid = if (i < hourlyPayments.size) hourlyPayments[i].coerceAtLeast(0) else 0

            if (quotes == 0 && paid == 0) {
                drawRoundRect(
                    color = emptyStubColor,
                    topLeft = Offset(x, h - minStub),
                    size = Size(barW, minStub),
                    cornerRadius = radius
                )
            } else {
                val seriesWidth = (barW - 1.dp.toPx()) / 2
                if (quotes > 0) {
                    val quoteH = ((quotes.toFloat() / maxVal) * usableH).coerceAtLeast(minStub)
                    drawRoundRect(
                        color = quoteBarColor,
                        topLeft = Offset(x, h - quoteH),
                        size = Size(seriesWidth, quoteH),
                        cornerRadius = radius
                    )
                }
                if (paid > 0) {
                    val payH = ((paid.toFloat() / maxVal) * usableH).coerceAtLeast(minStub)
                    drawRoundRect(
                        color = paymentBarColor,
                        topLeft = Offset(x + barW - seriesWidth, h - payH),
                        size = Size(seriesWidth, payH),
                        cornerRadius = radius
                    )
                }
            }
        }
    }
}

@Composable
private fun ActivityRowCard(
    entry: ActivityEntry,
    onOpenTx: (String) -> Unit,
    onCopySignature: (String) -> Unit
) {
    val npn = LocalNpnColors.current
    val row = entry.row
    val scope = rememberCoroutineScope()
    var copied by remember { mutableStateOf(false) }
    val hasSig = row.signature.isNotBlank()

    Surface(
        shape = RoundedCornerShape(22.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(22.dp))
            .clickable(enabled = hasSig) { onOpenTx(row.signature) }
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 13.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // Leading icon badge
            when (entry.kind) {
                ActivityKind.Payment -> {
                    Box(
                        modifier = Modifier
                            .size(38.dp)
                            .clip(RoundedCornerShape(13.dp))
                            .background(npn.neiroIconBg),
                        contentAlignment = Alignment.Center
                    ) {
                        Image(
                            painter = painterResource(R.drawable.neiro_coin),
                            contentDescription = null,
                            modifier = Modifier
                                .size(24.dp)
                                .clip(CircleShape)
                        )
                    }
                }
                ActivityKind.Quote -> {
                    Box(
                        modifier = Modifier
                            .size(38.dp)
                            .clip(RoundedCornerShape(13.dp))
                            .background(npn.solIconBg),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            painter = painterResource(R.drawable.ms_bolt),
                            contentDescription = null,
                            tint = npn.solIconFg,
                            modifier = Modifier.size(19.dp)
                        )
                    }
                }
            }

            // Center title + metadata
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                val title = when (entry.kind) {
                    ActivityKind.Payment -> row.purpose.ifBlank { stringResource(R.string.ui_payment_details_unavailable) }
                    ActivityKind.Quote -> row.purpose.ifBlank { stringResource(R.string.ui_transaction_quote) }
                }

                Text(
                    text = title,
                    style = MaterialTheme.typography.titleSmall.tabular(),
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis
                )

                val timeStr = relativeTime(row.timestampMs)
                val subtitle = when (entry.kind) {
                    ActivityKind.Payment -> buildString {
                        if (row.status == "finalized") append(stringResource(R.string.ui_earned_neiro, row.feeNeiro))
                        else if (hasSig) append(shortSig(row.signature))
                        if (timeStr.isNotEmpty()) {
                            if (isNotEmpty()) append(" · ")
                            append(timeStr)
                        }
                    }
                    ActivityKind.Quote -> buildString {
                        if (row.feeNeiro.isNotBlank()) append(stringResource(R.string.ui_quoted_fee_neiro, row.feeNeiro))
                        else if (row.ok) append(stringResource(R.string.ui_quoted_fee_sol, TransferQuote.units(row.feeLamports, 9)))
                        else if (!row.ok && row.errorCode != 0) append(stringResource(R.string.ui_err, row.errorCode))
                        if (timeStr.isNotEmpty()) {
                            if (isNotEmpty()) append(" · ")
                            append(timeStr)
                        }
                    }
                }

                if (subtitle.isNotEmpty()) {
                    Text(
                        text = subtitle,
                        style = if (entry.kind == ActivityKind.Payment && hasSig) {
                            MaterialTheme.typography.bodySmall.mono()
                        } else {
                            MaterialTheme.typography.bodySmall.tabular()
                        },
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            // Trailing status / latency / copy
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                if (entry.kind == ActivityKind.Payment) {
                    PaymentStatusPill(status = row.status)
                } else {
                    if (row.latencyMs > 0L) {
                        Surface(
                            shape = CircleShape,
                            color = MaterialTheme.colorScheme.surfaceContainerHigh,
                            contentColor = MaterialTheme.colorScheme.onSurfaceVariant
                        ) {
                            Text(
                                text = "${row.latencyMs} ms",
                                style = MaterialTheme.typography.labelSmall.tabular(),
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                            )
                        }
                    }
                }

                if (hasSig) {
                    IconButton(
                        onClick = {
                            onCopySignature(row.signature)
                            copied = true
                            scope.launch {
                                delay(2000)
                                copied = false
                            }
                        },
                        modifier = Modifier.size(32.dp)
                    ) {
                        Icon(
                            painter = painterResource(if (copied) R.drawable.ms_check else R.drawable.ms_content_copy),
                            contentDescription = stringResource(R.string.ui_copy_signature),
                            tint = if (copied) npn.successText else MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(16.dp)
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun PaymentStatusPill(status: String) {
    val npn = LocalNpnColors.current
    val (label, bg, fg) = when (status.lowercase()) {
        "finalized" -> Triple(stringResource(R.string.ui_finalized), npn.successContainer, npn.onSuccessContainer)
        "pending" -> Triple(stringResource(R.string.ui_pending), npn.warningContainer, npn.onWarningContainer)
        "failed" -> Triple(stringResource(R.string.ui_failed), MaterialTheme.colorScheme.errorContainer, MaterialTheme.colorScheme.onErrorContainer)
        "expired" -> Triple(stringResource(R.string.ui_expired), MaterialTheme.colorScheme.errorContainer, MaterialTheme.colorScheme.onErrorContainer)
        else -> Triple(status.replaceFirstChar { it.uppercase() }, MaterialTheme.colorScheme.surfaceContainerHigh, MaterialTheme.colorScheme.onSurfaceVariant)
    }
    Surface(shape = CircleShape, color = bg, contentColor = fg) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp)
        )
    }
}

private fun shortSig(sig: String): String =
    if (sig.length <= 14) sig else "${sig.take(6)}…${sig.takeLast(6)}"

@Composable
internal fun relativeTime(tsMs: Long): String {
    if (tsMs <= 0L) return ""
    val diffSec = ((System.currentTimeMillis() - tsMs) / 1000L).coerceAtLeast(0L)
    return when {
        diffSec < 60L -> stringResource(R.string.ui_s_ago, diffSec)
        diffSec < 3600L -> stringResource(R.string.ui_m_ago, diffSec / 60L)
        diffSec < 86400L -> stringResource(R.string.ui_h_ago, diffSec / 3600L)
        else -> stringResource(R.string.ui_d_ago, diffSec / 86400L)
    }
}
