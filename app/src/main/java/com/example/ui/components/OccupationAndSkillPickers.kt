package com.example.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Verified
import androidx.compose.material.icons.filled.WorkOutline
import androidx.compose.material.icons.automirrored.filled.Chat
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.OccupationCatalog
import com.example.data.OccupationCategory
import com.example.data.SkillLevel
import com.example.ui.i18n.LocalAppLanguage
import com.example.ui.i18n.LocalStrings
import com.example.ui.theme.MitrTheme
import com.example.ui.theme.mitrTextFieldColors

/**
 * Reusable searchable, categorized, multi-select occupation picker.
 * Type-ahead searches across both English and the active app language.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SearchableOccupationPicker(
    selectedOccupations: List<String>,
    onSelectionChange: (List<String>) -> Unit,
    modifier: Modifier = Modifier,
    title: String? = null,
    maxVisibleUnfiltered: Int = 18
) {
    val strings = LocalStrings.current
    val lang = LocalAppLanguage.current
    val c = MitrTheme.colors

    var searchQuery by remember { mutableStateOf("") }
    var selectedCategory by remember { mutableStateOf<OccupationCategory?>(null) }
    var showAll by remember { mutableStateOf(false) }

    val selectedCanonicalSet = remember(selectedOccupations) {
        selectedOccupations.map { OccupationCatalog.canonicalize(it) }.toSet()
    }

    val filteredItems = remember(searchQuery, selectedCategory, lang) {
        OccupationCatalog.search(
            query = searchQuery,
            lang = lang,
            category = selectedCategory
        )
    }

    val displayedItems = remember(filteredItems, searchQuery, selectedCategory, showAll) {
        if (searchQuery.isNotBlank() || selectedCategory != null || showAll) {
            filteredItems
        } else {
            filteredItems.take(maxVisibleUnfiltered)
        }
    }

    Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = title ?: strings.occupationsLabel,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                color = c.textPrimary
            )
            if (selectedCanonicalSet.isNotEmpty()) {
                Surface(
                    shape = RoundedCornerShape(999.dp),
                    color = c.accentContainer
                ) {
                    Text(
                        text = "${selectedCanonicalSet.size} ${strings.selectedCountSuffix}",
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = c.onAccentContainer
                    )
                }
            }
        }

        // Selected chips summary bar
        if (selectedCanonicalSet.isNotEmpty()) {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                selectedCanonicalSet.forEach { occ ->
                    FilterChip(
                        selected = true,
                        onClick = {
                            onSelectionChange(selectedCanonicalSet.filterNot { it == occ })
                        },
                        label = {
                            Text(
                                text = OccupationCatalog.localizedLabel(occ, lang),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        },
                        trailingIcon = {
                            Icon(
                                imageVector = Icons.Default.Close,
                                contentDescription = strings.cancel,
                                modifier = Modifier.size(16.dp)
                            )
                        },
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag("selected_occ_${occ.lowercase().replace(" ", "_")}"),
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = c.brandPrimary,
                            selectedLabelColor = c.onBrandPrimary,
                            selectedTrailingIconColor = c.onBrandPrimary
                        )
                    )
                }
            }
        }

        // Search input (type-ahead)
        OutlinedTextField(
            value = searchQuery,
            onValueChange = { searchQuery = it },
            placeholder = { Text(strings.searchOccupationsHint) },
            leadingIcon = {
                Icon(
                    imageVector = Icons.Default.Search,
                    contentDescription = strings.searchOccupationsHint
                )
            },
            trailingIcon = {
                if (searchQuery.isNotBlank()) {
                    IconButton(onClick = { searchQuery = "" }) {
                        Icon(Icons.Default.Close, contentDescription = strings.cancel)
                    }
                }
            },
            singleLine = true,
            shape = RoundedCornerShape(12.dp),
            colors = mitrTextFieldColors(),
            modifier = Modifier
                .fillMaxWidth()
                .testTag("occupation_search_input")
        )

        // Category filter pills
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            FilterChip(
                selected = selectedCategory == null,
                onClick = { selectedCategory = null },
                label = { Text(strings.allCategories) },
                modifier = Modifier
                    .heightIn(min = 48.dp)
                    .testTag("occ_cat_all")
            )
            OccupationCategory.entries.forEach { cat ->
                FilterChip(
                    selected = selectedCategory == cat,
                    onClick = { selectedCategory = if (selectedCategory == cat) null else cat },
                    label = { Text(cat.localizedLabel(lang)) },
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .testTag("occ_cat_${cat.name.lowercase()}")
                )
            }
        }

        // Multi-select occupation chips
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            displayedItems.forEach { item ->
                val isSelected = item.canonicalName in selectedCanonicalSet
                FilterChip(
                    selected = isSelected,
                    onClick = {
                        val next = if (isSelected) {
                            selectedCanonicalSet - item.canonicalName
                        } else {
                            selectedCanonicalSet + item.canonicalName
                        }
                        onSelectionChange(next.toList())
                    },
                    leadingIcon = if (isSelected) {
                        {
                            Icon(
                                imageVector = Icons.Default.Check,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp)
                            )
                        }
                    } else null,
                    label = {
                        Text(
                            text = item.localizedName(lang),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    },
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .testTag("occ_chip_${item.canonicalName.lowercase().replace(" ", "_")}")
                )
            }
        }

        if (searchQuery.isBlank() && selectedCategory == null && !showAll && filteredItems.size > maxVisibleUnfiltered) {
            OutlinedButton(
                onClick = { showAll = true },
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .testTag("occ_show_all_button")
            ) {
                Text("${strings.allCategories} (${filteredItems.size})")
            }
        }
    }
}

/**
 * Required 2-option Skill Level selector (Unskilled / Skilled).
 */
@Composable
fun SkillLevelSelector(
    selected: SkillLevel,
    onSelect: (SkillLevel) -> Unit,
    modifier: Modifier = Modifier,
    showError: Boolean = false
) {
    val strings = LocalStrings.current
    val lang = LocalAppLanguage.current
    val c = MitrTheme.colors

    Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            text = "${strings.skillLevelTitle} *",
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.SemiBold,
            color = if (showError) c.error else c.textPrimary
        )
        Text(
            text = strings.skillLevelRequiredHint,
            style = MaterialTheme.typography.bodySmall,
            color = if (showError) c.error else c.textSecondary
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            SkillLevel.SELECTABLE.forEach { level ->
                val isSelected = selected == level
                val tag = if (level == SkillLevel.SKILLED) "skill_level_skilled" else "skill_level_unskilled"
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = if (isSelected) c.brandPrimary else c.surfaceVariant,
                    border = BorderStroke(
                        width = if (isSelected) 2.dp else 1.dp,
                        color = if (isSelected) c.brandPrimary else if (showError) c.error else c.border
                    ),
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 52.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .clickable { onSelect(level) }
                        .testTag(tag)
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 12.dp),
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        if (isSelected) {
                            Icon(
                                imageVector = Icons.Default.Check,
                                contentDescription = null,
                                tint = c.onBrandPrimary,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(Modifier.width(6.dp))
                        }
                        Text(
                            text = level.localizedLabel(lang),
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.SemiBold,
                            color = if (isSelected) c.onBrandPrimary else c.textPrimary
                        )
                    }
                }
            }
        }
    }
}

/**
 * Compact badge showing Skilled / Unskilled on worker cards and profile headers.
 */
@Composable
fun SkillLevelBadge(
    skillLevel: SkillLevel,
    modifier: Modifier = Modifier
) {
    if (skillLevel == SkillLevel.UNSPECIFIED) return
    val lang = LocalAppLanguage.current
    val c = MitrTheme.colors
    val isSkilled = skillLevel == SkillLevel.SKILLED
    Surface(
        shape = RoundedCornerShape(8.dp),
        color = if (isSkilled) c.infoContainer else c.warningContainer,
        modifier = modifier.testTag("skill_badge_${skillLevel.storageValue.lowercase()}")
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Icon(
                imageVector = if (isSkilled) Icons.Default.Verified else Icons.Default.WorkOutline,
                contentDescription = null,
                tint = if (isSkilled) c.onInfoContainer else c.onWarningContainer,
                modifier = Modifier.size(13.dp)
            )
            Text(
                text = skillLevel.localizedLabel(lang),
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.SemiBold,
                color = if (isSkilled) c.onInfoContainer else c.onWarningContainer
            )
        }
    }
}

/**
 * Reusable unlocked phone number bar with Call + WhatsApp action buttons.
 */
@Composable
fun ContactCallWhatsAppBar(
    phoneNumber: String,
    onCall: (String) -> Unit,
    onWhatsApp: (String) -> Unit,
    modifier: Modifier = Modifier,
    workerName: String = "",
    testTagPrefix: String = "contact"
) {
    val strings = LocalStrings.current
    val c = MitrTheme.colors
    val cleanPhone = phoneNumber.trim()

    Surface(
        shape = RoundedCornerShape(12.dp),
        color = c.successContainer,
        border = BorderStroke(1.dp, c.success.copy(alpha = 0.35f)),
        modifier = modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = strings.phoneUnlockedLabel,
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = c.onSuccessContainer
                )
                Text(
                    text = cleanPhone.ifBlank { strings.phoneNotAvailableLabel },
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    color = c.onSuccessContainer,
                    modifier = Modifier.testTag("${testTagPrefix}_phone_text")
                )
            }
            if (cleanPhone.isNotBlank()) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Button(
                        onClick = { onCall(cleanPhone) },
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 48.dp)
                            .testTag("${testTagPrefix}_call_button"),
                        shape = RoundedCornerShape(10.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = c.success,
                            contentColor = Color.White
                        ),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Call,
                            contentDescription = strings.call,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(strings.call, fontWeight = FontWeight.SemiBold)
                    }
                    Button(
                        onClick = { onWhatsApp(cleanPhone) },
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 48.dp)
                            .testTag("${testTagPrefix}_whatsapp_button"),
                        shape = RoundedCornerShape(10.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = Color(0xFF128C7E),
                            contentColor = Color.White
                        ),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp)
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.Chat,
                            contentDescription = strings.whatsapp,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(strings.whatsapp, fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }
    }
}

/**
 * Migration prompt shown to existing labourers whose profile does not yet have a Skill Level set.
 */
@Composable
fun SkillLevelMigrationPromptCard(
    onSelectSkillLevel: (SkillLevel) -> Unit,
    isSaving: Boolean,
    modifier: Modifier = Modifier
) {
    val strings = LocalStrings.current
    val lang = LocalAppLanguage.current
    val c = MitrTheme.colors

    Card(
        modifier = modifier
            .fillMaxWidth()
            .testTag("skill_level_migration_card"),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = c.warningContainer),
        border = BorderStroke(1.dp, c.warning.copy(alpha = 0.45f))
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text(
                text = strings.skillLevelPromptTitle,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold,
                color = c.onWarningContainer
            )
            Text(
                text = strings.skillLevelPromptBody,
                style = MaterialTheme.typography.bodySmall,
                color = c.onWarningContainer
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                SkillLevel.SELECTABLE.forEach { level ->
                    Button(
                        onClick = { onSelectSkillLevel(level) },
                        enabled = !isSaving,
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 48.dp)
                            .testTag("migrate_skill_${level.storageValue.lowercase()}"),
                        shape = RoundedCornerShape(10.dp)
                    ) {
                        Text(level.localizedLabel(lang), fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }
    }
}
