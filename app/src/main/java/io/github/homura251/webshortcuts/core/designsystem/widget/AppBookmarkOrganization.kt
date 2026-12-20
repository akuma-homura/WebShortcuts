package io.github.homura251.webshortcuts.core.designsystem.widget

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import io.github.homura251.webshortcuts.R
import io.github.homura251.webshortcuts.core.designsystem.theme.AppSpacing
import io.github.homura251.webshortcuts.data.BookmarkTag
import io.github.homura251.webshortcuts.shortcuts.BrowserOption
import io.github.homura251.webshortcuts.ui.browserLabel
import io.github.homura251.webshortcuts.ui.components.ConnectedActionItem
import io.github.homura251.webshortcuts.ui.components.ConnectedGroup
import io.github.homura251.webshortcuts.ui.components.ExpressiveFilterChip
import io.github.homura251.webshortcuts.ui.components.ExpressiveTextButton
import io.github.homura251.webshortcuts.ui.components.SectionHeader

/** Location and labels edit the same bookmark draft and are saved together. */
@Composable
internal fun AppBookmarkOrganization(
    location: String,
    placementCount: Int,
    adding: Boolean,
    tags: List<BookmarkTag>,
    selectedTagIds: Set<String>,
    newTagNames: List<String>,
    enabled: Boolean,
    onChooseFolder: () -> Unit,
    onToggleTag: (String) -> Unit,
    onEditTags: () -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(AppSpacing.compact)) {
        SectionHeader(stringResource(R.string.touch_organization_title))
        ConnectedGroup {
            ConnectedActionItem(
                index = 0, count = 1,
                title = location,
                supporting = when {
                    adding -> stringResource(R.string.editor_add_location)
                    placementCount > 1 -> stringResource(R.string.editor_this_location, placementCount)
                    else -> stringResource(R.string.folder_location)
                },
                icon = AppSymbols.Folder,
                enabled = enabled,
                onClick = onChooseFolder,
                modifier = Modifier.testTag("editor_folder"),
                trailingContent = { Icon(AppSymbols.KeyboardArrowRight, contentDescription = null) },
            )
        }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.touch_organization_hint), Modifier.weight(1f))
            ExpressiveTextButton(
                onClick = onEditTags, enabled = enabled,
                modifier = Modifier.heightIn(min = AppSpacing.minimumTouchTarget).testTag("editor_tags"),
            ) { Text(stringResource(R.string.touch_more_tags)) }
        }
        if (tags.isNotEmpty() || newTagNames.isNotEmpty()) LazyRow(
            modifier = Modifier.fillMaxWidth().testTag("editor_tag_choices"),
            horizontalArrangement = Arrangement.spacedBy(AppSpacing.compact),
        ) {
            items(tags, key = { "tag:${it.id}" }) { tag ->
                ExpressiveFilterChip(
                    selected = tag.id in selectedTagIds,
                    onClick = { onToggleTag(tag.id) }, enabled = enabled,
                    label = { Text(tag.name) },
                    modifier = Modifier.heightIn(min = AppSpacing.minimumTouchTarget).testTag("editor_toggle_tag_${tag.id}"),
                )
            }
            items(newTagNames, key = { "new:$it" }) { name ->
                ExpressiveFilterChip(
                    selected = true, onClick = onEditTags, enabled = enabled,
                    label = { Text(name) }, modifier = Modifier.heightIn(min = AppSpacing.minimumTouchTarget),
                )
            }
        }
    }
}

@Composable
internal fun AppBookmarkBrowser(
    packageName: String?,
    browsers: List<BrowserOption>,
    enabled: Boolean,
    onChooseBrowser: () -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(AppSpacing.compact)) {
        SectionHeader(stringResource(R.string.browser_section))
        ConnectedGroup {
            ConnectedActionItem(
                index = 0, count = 1,
                title = browserLabel(packageName, browsers),
                onClick = onChooseBrowser,
                supporting = stringResource(R.string.browser_section_hint),
                icon = AppSymbols.Language,
                enabled = enabled,
                modifier = Modifier.testTag("editor_browser"),
                trailingContent = { Icon(AppSymbols.OpenInNew, null) },
            )
        }
    }
}
