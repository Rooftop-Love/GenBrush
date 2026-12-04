package com.example.genbrush.ui.tasks

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.PendingActions
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.genbrush.data.local.db.GenerationTaskEntity
import com.example.genbrush.ui.components.StudioEmptyState
import com.example.genbrush.ui.components.StudioHeader
import com.example.genbrush.ui.localization.LocalStrings
import com.example.genbrush.ui.theme.studioColors
import java.text.DateFormat
import java.util.Date

@Composable
fun GenerationTasksScreen(
    viewModel: GenerationTaskViewModel,
    onOpenImage: (String) -> Unit
) {
    val tasks by viewModel.tasks.collectAsState()
    val s = LocalStrings.current
    val studioColors = MaterialTheme.studioColors

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
    ) {
        StudioHeader(
            title = s.tasksTitle,
            countBadge = tasks.size.takeIf { it > 0 }?.toString(),
            actions = {
                TextButton(onClick = viewModel::refreshRecovery) { Text(s.tasksRefresh) }
            }
        )
        if (tasks.isEmpty()) {
            StudioEmptyState(
                icon = Icons.Outlined.PendingActions,
                title = s.tasksEmpty,
                subtitle = s.tasksEmptyHint,
                modifier = Modifier.weight(1f)
            )
        } else {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = androidx.compose.foundation.layout.PaddingValues(
                    start = 20.dp,
                    end = 20.dp,
                    bottom = 24.dp
                ),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                item {
                    Text(
                        text = s.taskRecoveryNotice + "\n" + s.taskInterruptedNotice,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(bottom = 4.dp)
                    )
                }
                items(tasks, key = { it.id }) { task ->
                    TaskCard(
                        task = task,
                        providerName = viewModel.providerName(task),
                        onCancel = { viewModel.cancel(task.id) },
                        onOpenImage = { onOpenImage(task.resultImageId.orEmpty()) }
                    )
                }
            }
        }
    }
}

@Composable
private fun TaskCard(
    task: GenerationTaskEntity,
    providerName: String,
    onCancel: () -> Unit,
    onOpenImage: () -> Unit
) {
    val s = LocalStrings.current
    val studioColors = MaterialTheme.studioColors
    val statusLabel = when (task.status) {
        GenerationTaskEntity.STATUS_SUBMITTING -> s.taskStatusSubmitting
        GenerationTaskEntity.STATUS_RUNNING -> s.taskStatusRunning
        GenerationTaskEntity.STATUS_SUCCEEDED -> s.taskStatusSucceeded
        GenerationTaskEntity.STATUS_FAILED -> s.taskStatusFailed
        GenerationTaskEntity.STATUS_CANCELED -> s.taskStatusCanceled
        else -> s.taskStatusUnknown
    }
    val statusColor = when (task.status) {
        GenerationTaskEntity.STATUS_SUCCEEDED -> studioColors.success
        GenerationTaskEntity.STATUS_FAILED -> MaterialTheme.colorScheme.error
        else -> MaterialTheme.colorScheme.onSurfaceVariant
    }

    Surface(
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(1.dp, studioColors.hairline),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = statusLabel,
                    style = MaterialTheme.typography.labelLarge,
                    color = statusColor,
                    modifier = Modifier.weight(1f)
                )
                Text(
                    text = DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT)
                        .format(Date(task.createdAt)),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Text(
                text = task.prompt,
                style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.Medium),
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = "$providerName · ${task.model} · ${task.size.replace('*', '×')}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = if (task.isAsync) s.taskModeAsync else s.taskModeSync,
                style = MaterialTheme.typography.labelSmall,
                color = if (task.isAsync) studioColors.success else MaterialTheme.colorScheme.onSurfaceVariant
            )
            task.errorMessage?.let { message ->
                Text(
                    text = message,
                    style = MaterialTheme.typography.bodySmall,
                    color = if (task.status == GenerationTaskEntity.STATUS_FAILED) {
                        MaterialTheme.colorScheme.error
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    }
                )
            }
            if (task.isActive || task.status == GenerationTaskEntity.STATUS_SUCCEEDED) {
                Spacer(Modifier.height(2.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (task.isActive) {
                        TextButton(onClick = onCancel) { Text(s.tasksCancel) }
                    }
                    if (task.status == GenerationTaskEntity.STATUS_SUCCEEDED && !task.resultImageId.isNullOrBlank()) {
                        TextButton(onClick = onOpenImage) { Text(s.tasksViewImage) }
                    }
                }
            }
        }
    }
}
