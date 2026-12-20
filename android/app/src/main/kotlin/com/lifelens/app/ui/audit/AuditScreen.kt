package com.lifelens.app.ui.audit

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.lifelens.app.R
import com.lifelens.app.data.PolicyRepository
import com.lifelens.core.database.AuditLogEntity
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import java.text.DateFormat
import java.util.Date
import javax.inject.Inject

@HiltViewModel
class AuditViewModel @Inject constructor(repository: PolicyRepository) : ViewModel() {
    val entries: StateFlow<List<AuditLogEntity>> = repository.observeAudit()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())
}

@Composable
fun AuditScreen(viewModel: AuditViewModel = hiltViewModel()) {
    val entries by viewModel.entries.collectAsStateWithLifecycle()
    val format = DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.MEDIUM)

    Column(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
        Text(
            stringResource(R.string.audit_title),
            style = MaterialTheme.typography.headlineSmall,
            modifier = Modifier.padding(vertical = 12.dp),
        )
        if (entries.isEmpty()) Text(stringResource(R.string.audit_empty))
        LazyColumn {
            items(entries, key = { it.id }) { e ->
                Column(Modifier.padding(vertical = 8.dp)) {
                    Text("${e.action} · ${e.outcome}", style = MaterialTheme.typography.titleSmall)
                    e.packageName?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
                    e.detail?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
                    Text(format.format(Date(e.timestampMillis)), style = MaterialTheme.typography.bodySmall)
                    if (e.repeatCount > 1) {
                        Text(
                            pluralStringResource(R.plurals.audit_repeated, e.repeatCount, e.repeatCount, format.format(Date(e.lastTimestampMillis))),
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                }
                HorizontalDivider()
            }
        }
    }
}
