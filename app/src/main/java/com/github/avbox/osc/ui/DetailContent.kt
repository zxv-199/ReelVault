package com.github.avbox.osc.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.graphics.Color
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.github.avbox.osc.R
import com.github.avbox.osc.bean.VodInfo
import com.github.avbox.osc.api.ApiConfig
import com.github.avbox.osc.data.FollowDays
import com.github.avbox.osc.ui.components.FollowReminderSheet

internal val HeroScrollFadeDistance = 300.dp

internal fun heroScrollProgress(firstVisibleIndex: Int, firstVisibleOffset: Int, referencePx: Int): Float = when {
    firstVisibleIndex > 0 -> 1f
    firstVisibleIndex < 0 -> 0f
    referencePx <= 0 -> 0f
    else -> (firstVisibleOffset.toFloat() / referencePx).coerceIn(0f, 1f)
}

@Composable
internal fun DetailContent(
    activity: DetailActivity,
    vm: DetailViewModel,
    listState: LazyListState,
    onPosterPic: (String) -> Unit,
    onSeed: (Int?) -> Unit,
) {
    val vodUi by vm.vodUi.collectAsState()
    val info = vodUi?.info ?: return

    val flags = info.seriesFlags.orEmpty()
    val currentFlag = info.playFlag
    val episodes = info.seriesMap?.get(currentFlag).orEmpty()
    val playIndex = info.playIndex
    val collected by vm.collected.collectAsState()
    val followRecord by vm.follow.collectAsState()
    val description = remember(info.des) { removeHtmlTag(info.des) }
    var followScheduleOpen by rememberSaveable { mutableStateOf(false) }

    val currentSource = ApiConfig.get().getSource(vm.firstsourceKey)
    val displaySourceName = currentSource?.name ?: vm.firstsourceKey
    val heroRollPaused by vm.fullScreen.collectAsState()

    LazyColumn(
        state = listState,
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(bottom = 32.dp),
    ) {
        val tv = com.github.avbox.osc.BuildConfig.TV_MODE
        val flagsBlock: @Composable () -> Unit = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 14.dp),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 24.dp, end = 24.dp, bottom = 10.dp),
                ) {
                    SectionTitleIcon(painterResource(R.drawable.ic_detail_line))
                    Text(
                        text = stringResource(R.string.detail_line),
                        style = MaterialTheme.typography.titleLarge,
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.padding(start = 8.dp),
                    )
                    Spacer(Modifier.weight(1f))
                    Text(
                        text = stringResource(R.string.detail_source, displaySourceName),
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier
                            .padding(start = 12.dp)
                            .widthIn(max = 220.dp),
                    )
                }
                LazyRow(
                    contentPadding = PaddingValues(horizontal = 24.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    itemsIndexed(flags, key = { i, f -> "${i}_${f.name}" }) { _, flag ->
                        LineCard(
                            name = flag.name ?: "",
                            count = info.seriesMap?.get(flag.name)?.size ?: 0,
                            selected = flag.name == currentFlag,
                            onClick = { vm.onFlagClick(flag.name ?: "") },
                        )
                    }
                }
            }
        }

        if (tv) {
            item(key = "tv_head") {
                TvDetailHead(
                    info = info,
                    description = description,
                    onPlay = { vm.onPlayRequested(DetailPlaybackEntry.PlayCapsule) },
                    onBack = { activity.onBackPressedDispatcher.onBackPressed() },
                )
            }
            if (flags.isNotEmpty()) {
                item(key = "flags") { flagsBlock() }
            }
            if (episodes.isNotEmpty()) {
                item(key = "episodes") {
                    TvEpisodeGrid(vm, info, episodes, playIndex)
                }
            }
        } else {
            item(key = "hero") {
                DetailHero(
                    title = info.name ?: "TVBox",
                    altTitle = info.en,
                    picture = info.pic,
                    year = info.year,
                    area = info.area,
                    type = info.type,
                    note = info.note,
                    description = description,
                    collected = collected,
                    followed = followRecord != null,
                    onPosterPic = onPosterPic,
                    onSeed = onSeed,
                    onBack = { activity.onBackPressedDispatcher.onBackPressed() },
                    onPlay = { vm.onPlayRequested(DetailPlaybackEntry.PlayCapsule) },
                    onMusic = { activity.openMusicPlayer() },
                    onCast = { activity.openCast() },
                    onCollect = { vm.toggleCollect() },
                    onFollow = { followScheduleOpen = true },
                    vm = vm,
                    rollPaused = heroRollPaused,
                )
            }

            if (episodes.isNotEmpty()) {
                item(key = "episodes") {
                    EpisodeRow(vm, info, episodes, playIndex, currentFlag)
                }
            }

            if (flags.isNotEmpty()) {
                item(key = "flags") { flagsBlock() }
            }
        }

        item(key = "sources") {
            SourceSection(vm, currentSourceName = displaySourceName)
        }

        item(key = "tmdb_info") {
            TmdbCastSection(vm, info.name, info.en, info.year)
        }

        item(key = "tmdb_genres") {
            TmdbGenreSection(vm, info.name, info.en, info.year)
        }
    }

    if (followScheduleOpen) {
        FollowReminderSheet(
            initialDays = followRecord?.let { FollowDays.decode(it.updateDays) }?.takeIf { it.isNotEmpty() }
                ?: setOf(0),
            initialHour = followRecord?.updateHour ?: 21,
            onDismissRequest = { followScheduleOpen = false },
            onSave = { days, hour -> vm.saveFollow(days, hour) },
        )
    }
}

@Composable
private fun LineCard(
    name: String,
    count: Int,
    selected: Boolean,
    onClick: () -> Unit,
) {
    DetailItemCard(
        selected = selected,
        onClick = onClick,
        modifier = Modifier.width(DetailItemWidth),
    ) {
        Text(
            text = name,
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            text = stringResource(R.string.detail_line_video_count, count),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            modifier = Modifier.padding(top = 6.dp),
        )
    }
}

/**
 * TV first screen: the phone hero pushed the play lines and the episode list below the fold, so a
 * remote user saw a full-bleed poster and nothing to pick. This header is deliberately short.
 */
@Composable
private fun TvDetailHead(
    info: VodInfo,
    description: String?,
    onPlay: () -> Unit,
    onBack: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 24.dp, end = 24.dp, top = 20.dp),
    ) {
        Text(
            text = info.name.orEmpty(),
            style = MaterialTheme.typography.headlineMedium,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        val meta = listOfNotNull(
            info.note?.takeIf { it.isNotBlank() },
            info.year.takeIf { it > 0 }?.toString(),
            info.area?.takeIf { it.isNotBlank() },
            info.type?.takeIf { it.isNotBlank() },
        ).joinToString(" · ")
        if (meta.isNotEmpty()) {
            Text(
                text = meta,
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(top = 6.dp),
            )
        }
        if (!description.isNullOrBlank()) {
            Text(
                text = description,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(top = 8.dp),
            )
        }
        Row(
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            modifier = Modifier.padding(top = 12.dp, bottom = 4.dp),
        ) {
            Box(
                modifier = Modifier
                    .background(Color(0xFFE50914), RoundedCornerShape(26.dp))
                    .clickable { onPlay() }
                    .padding(horizontal = 24.dp, vertical = 10.dp),
            ) {
                Text(
                    text = "▶ 播放",
                    color = Color.White,
                    fontWeight = FontWeight.Bold,
                    style = MaterialTheme.typography.titleMedium,
                )
            }
            Box(
                modifier = Modifier
                    .background(Color(0x33FFFFFF), RoundedCornerShape(26.dp))
                    .clickable { onBack() }
                    .padding(horizontal = 24.dp, vertical = 10.dp),
            ) {
                Text(
                    text = "返回",
                    color = Color.White,
                    style = MaterialTheme.typography.titleMedium,
                )
            }
        }
    }
}
