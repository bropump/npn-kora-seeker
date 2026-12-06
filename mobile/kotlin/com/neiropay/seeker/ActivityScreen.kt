package com.neiropay.seeker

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
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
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

private enum class ActivityKind { Payment, Quote, Call }

private data class ActivityEntry(
    val key: String,
    val kind: ActivityKind,
    val row: Earnings.EventRow
)

@Composable
internal fun ActivityTab(state: MainScreenState, callbacks: MainScreenCallbacks) {
    val npn = LocalNpnColors.current
    val snap = state.analyticsSnapshot
    var filterIndex by remember { mutableIntStateOf(0) }

    val totalPayments = snap?.totalPayments ?: 0
    val payments24h = snap?.payments24h ?: 0
    val totalQuotes = snap?.totalQuotes ?: 0
    val quotes24h = snap?.quotes24h ?: 0
    val totalRequests24h = snap?.totalRequests24h ?: 0
    val successRequests24h = snap?.successRequests24h ?: 0
    val avgLatencyMs = snap?.avgLatencyMs ?: 0L
    val hourlyCounts = snap?.hourlyCounts ?: IntArray(24)
    val hourlyPayments = snap?.hourlyPayments ?: IntArray(24)

    val successPct = if (totalRequests24h > 0) {
        ((successRequests24h * 100L) / totalRequests24h).coerceIn(0L, 100L).toInt()
    } else -1

    val entries = remember(snap, filterIndex) {
        if (snap == null) emptyList()
        else when (filterIndex) {
            1 -> snap.payments.mapIndexed { idx, row ->
                ActivityEntry("p-${row.signature}-$idx", ActivityKind.Payment, row)
            }
            2 -> snap.events.filter { it.method == "estimateTransactionFee" }.map { row ->
                ActivityEntry("q-${row.id}", ActivityKind.Quote, row)
            }
            3 -> snap.events.map { row ->
                ActivityEntry("c-${row.id}", ActivityKind.Call, row)
            }
            else -> {
                val paymentSigs = HashSet<String>(snap.payments.size * 2)
                val merged = ArrayList<ActivityEntry>(snap.payments.size + snap.events.size)
                snap.payments.forEachIndexed { idx, row ->
                    if (row.signature.isNotEmpty()) paymentSigs.add(row.signature)
                    merged.add(ActivityEntry("p-${row.signature}-$idx", ActivityKind.Payment, row))
                }
                snap.events.forEach { row ->
                    if (row.signature.isNotEmpty() && paymentSigs.contains(row.signature)) return@forEach
                    val kind = if (row.method == "estimateTransactionFee") ActivityKind.Quote else ActivityKind.Call
                    merged.add(ActivityEntry("e-${row.id}", kind, row))
                }
                merged.sortWith(compareByDescending<ActivityEntry> { it.row.timestampMs }.thenByDescending { it.row.id })
                merged
            }
        }
    }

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
                    label = "Payments",
                    value = totalPayments.toString(),
                    subLabel = if (payments24h > 0) "+$payments24h today" else "Finalized",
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
                    label = "Quotes",
                    value = totalQuotes.toString(),
                    subLabel = if (quotes24h > 0) "+$quotes24h today" else "Fee checks",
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

        item(key = "kpi-row-2") {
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
                    containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                    label = "Avg speed",
                    value = if (avgLatencyMs > 0L) "$avgLatencyMs ms" else "—",
                    subLabel = "Last 24h"
                )
                ActivityKpiTile(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight(),
                    containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                    label = "Success",
                    value = if (successPct >= 0) "$successPct%" else "—",
                    subLabel = "$totalRequests24h calls"
                )
            }
        }

        // 2. 24-Hour Activity Chart Card
        item(key = "chart") {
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
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = "Last 24 hours",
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
                                    text = "Calls",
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
                                    text = "Payments",
                                    style = MaterialTheme.typography.labelSmall,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                                )
                            }
                            IconButton(
                                onClick = callbacks::onRefreshActivity,
                                enabled = !state.refreshingActivity,
                                modifier = Modifier.size(32.dp)
                            ) {
                                if (state.refreshingActivity) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(16.dp),
                                        strokeWidth = 2.dp
                                    )
                                } else {
                                    Icon(
                                        painter = painterResource(R.drawable.ms_refresh),
                                        contentDescription = "Refresh activity",
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                            }
                        }
                    }

                    HourlyBarChart(
                        hourlyCounts = hourlyCounts,
                        hourlyPayments = hourlyPayments,
                        requestBarColor = MaterialTheme.colorScheme.primary.copy(alpha = if (npn.isDark) 0.36f else 0.28f),
                        paymentBarColor = if (npn.isDark) npn.heroAccent else MaterialTheme.colorScheme.primary,
                        emptyStubColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                        gridLineColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = "24h ago",
                            style = MaterialTheme.typography.labelSmall.tabular(),
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Text(
                            text = "12h",
                            style = MaterialTheme.typography.labelSmall.tabular(),
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Text(
                            text = "Now",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }

        // 3. Filter Segmented Row
        item(key = "filters") {
            val filters = listOf("All", "Payments", "Quotes", "Calls")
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
                            text = "No activity yet",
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
                    text = label,
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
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
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

@Composable
private fun HourlyBarChart(
    hourlyCounts: IntArray,
    hourlyPayments: IntArray,
    requestBarColor: Color,
    paymentBarColor: Color,
    emptyStubColor: Color,
    gridLineColor: Color
) {
    val buckets = 24
    val maxVal = remember(hourlyCounts, hourlyPayments) {
        var m = 1
        for (i in 0 until buckets) {
            val c = if (i < hourlyCounts.size) hourlyCounts[i] else 0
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
            val total = if (i < hourlyCounts.size) hourlyCounts[i].coerceAtLeast(0) else 0
            val paid = if (i < hourlyPayments.size) hourlyPayments[i].coerceAtLeast(0) else 0

            if (total == 0 && paid == 0) {
                drawRoundRect(
                    color = emptyStubColor,
                    topLeft = Offset(x, h - minStub),
                    size = Size(barW, minStub),
                    cornerRadius = radius
                )
            } else {
                val reqCount = maxOf(total, paid)
                val reqH = ((reqCount.toFloat() / maxVal) * usableH).coerceAtLeast(6.dp.toPx())
                drawRoundRect(
                    color = requestBarColor,
                    topLeft = Offset(x, h - reqH),
                    size = Size(barW, reqH),
                    cornerRadius = radius
                )
                if (paid > 0) {
                    val payH = ((paid.toFloat() / maxVal) * usableH).coerceAtLeast(6.dp.toPx())
                    drawRoundRect(
                        color = paymentBarColor,
                        topLeft = Offset(x, h - payH),
                        size = Size(barW, payH),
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
                ActivityKind.Call -> {
                    val isSign = row.method == "signTransaction" || row.method == "signAndSendTransaction"
                    Box(
                        modifier = Modifier
                            .size(38.dp)
                            .clip(RoundedCornerShape(13.dp))
                            .background(if (isSign) npn.withdrawWellBg else MaterialTheme.colorScheme.surfaceContainerHigh),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            painter = painterResource(if (isSign) R.drawable.ms_receipt_long else R.drawable.ms_dns),
                            contentDescription = null,
                            tint = if (isSign) npn.withdrawWellFg else MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(18.dp)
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
                    ActivityKind.Payment -> {
                        if (row.feeNeiro.isNotBlank() && row.feeNeiro != "0") "+${row.feeNeiro} NEIRO"
                        else "Payment"
                    }
                    ActivityKind.Quote -> {
                        if (row.ok && row.feeNeiro.isNotBlank()) "${row.feeNeiro} NEIRO"
                        else "Fee quote"
                    }
                    ActivityKind.Call -> friendlyMethod(row.method)
                }

                Text(
                    text = title,
                    style = MaterialTheme.typography.titleSmall.tabular(),
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )

                val timeStr = relativeTime(row.timestampMs)
                val subtitle = when (entry.kind) {
                    ActivityKind.Payment -> buildString {
                        if (hasSig) append(shortSig(row.signature))
                        if (timeStr.isNotEmpty()) {
                            if (isNotEmpty()) append(" · ")
                            append(timeStr)
                        }
                    }
                    ActivityKind.Quote -> buildString {
                        if (row.feeLamports > 0L) append("${row.feeLamports} lamports")
                        else if (!row.ok && row.errorCode != 0) append("Err ${row.errorCode}")
                        if (timeStr.isNotEmpty()) {
                            if (isNotEmpty()) append(" · ")
                            append(timeStr)
                        }
                    }
                    ActivityKind.Call -> buildString {
                        if (row.feeNeiro.isNotBlank()) append("${row.feeNeiro} NEIRO")
                        else if (hasSig) append(shortSig(row.signature))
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
                    if (!row.ok) {
                        Surface(
                            shape = CircleShape,
                            color = MaterialTheme.colorScheme.errorContainer,
                            contentColor = MaterialTheme.colorScheme.onErrorContainer
                        ) {
                            Text(
                                text = if (row.errorCode != 0) "Err ${row.errorCode}" else "Err",
                                style = MaterialTheme.typography.labelSmall.tabular(),
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                            )
                        }
                    } else if (entry.kind == ActivityKind.Call) {
                        Surface(
                            shape = CircleShape,
                            color = npn.successContainer,
                            contentColor = npn.onSuccessContainer
                        ) {
                            Text(
                                text = "OK",
                                style = MaterialTheme.typography.labelSmall,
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
                            contentDescription = "Copy signature",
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
        "finalized" -> Triple("Finalized", npn.successContainer, npn.onSuccessContainer)
        "pending" -> Triple("Pending", npn.warningContainer, npn.onWarningContainer)
        "failed" -> Triple("Failed", MaterialTheme.colorScheme.errorContainer, MaterialTheme.colorScheme.onErrorContainer)
        "expired" -> Triple("Expired", MaterialTheme.colorScheme.errorContainer, MaterialTheme.colorScheme.onErrorContainer)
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

private fun friendlyMethod(method: String): String = when (method) {
    "estimateTransactionFee" -> "Fee quote"
    "signTransaction" -> "Co-sign"
    "signAndSendTransaction" -> "Sign & send"
    "getBlockhash" -> "Blockhash"
    "getConfig" -> "Config"
    "getPayerSigner" -> "Payer signer"
    "getSupportedTokens" -> "Supported tokens"
    "getVersion" -> "Version"
    "liveness" -> "Health check"
    else -> method.ifBlank { "RPC call" }
}

private fun shortSig(sig: String): String =
    if (sig.length <= 14) sig else "${sig.take(6)}…${sig.takeLast(6)}"

private fun relativeTime(tsMs: Long): String {
    if (tsMs <= 0L) return ""
    val diffSec = ((System.currentTimeMillis() - tsMs) / 1000L).coerceAtLeast(0L)
    return when {
        diffSec < 60L -> "${diffSec}s ago"
        diffSec < 3600L -> "${diffSec / 60L}m ago"
        diffSec < 86400L -> "${diffSec / 3600L}h ago"
        else -> "${diffSec / 86400L}d ago"
    }
}
