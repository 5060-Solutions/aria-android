package com.solutions5060.aria.wear.glance

import android.content.Context
import androidx.wear.protolayout.ActionBuilders
import androidx.wear.protolayout.DeviceParametersBuilders.DeviceParameters
import androidx.wear.protolayout.LayoutElementBuilders
import androidx.wear.protolayout.LayoutElementBuilders.LayoutElement
import androidx.wear.protolayout.ModifiersBuilders.Clickable
import androidx.wear.protolayout.material3.Typography
import androidx.wear.protolayout.material3.buttonGroup
import androidx.wear.protolayout.material3.textButton
import androidx.wear.protolayout.material3.materialScope
import androidx.wear.protolayout.material3.primaryLayout
import androidx.wear.protolayout.material3.text
import androidx.wear.protolayout.material3.textEdgeButton
import androidx.wear.protolayout.material3.icon
import androidx.wear.protolayout.DimensionBuilders.dp
import androidx.wear.protolayout.ResourceBuilders
import androidx.wear.protolayout.modifiers.LayoutModifier
import androidx.wear.protolayout.modifiers.contentDescription
import androidx.wear.protolayout.types.layoutString
import com.solutions5060.aria.wear.R
import com.solutions5060.aria.wear.WearMainActivity
import com.solutions5060.aria.wear.status.WatchLineStatus
import com.solutions5060.aria.wear.ui.StartRoute

/** The tile: three counts that open their screens, and the keypad. */
object AriaTileLayout {
    /**
     * Each count is named by an icon under it rather than a word: three words side by side do not
     * fit a 192 dp round at a readable size (12 sp and up), least of all at the largest system font
     * size or in German ("Nachrichten"). The word is the count's spoken label instead.
     */
    internal val COUNT_ICONS: Map<String, Int> = linkedMapOf(
        "ic_tile_voicemail" to R.drawable.ic_tile_voicemail,
        "ic_tile_missed" to R.drawable.ic_tile_missed,
        "ic_tile_messages" to R.drawable.ic_tile_messages,
    )

    /** The images the layout refers to, for the tile's resources request. */
    fun resources(version: String): ResourceBuilders.Resources = ResourceBuilders.Resources.Builder()
        .setVersion(version)
        .apply {
            COUNT_ICONS.forEach { (id, res) ->
                addIdToImageMapping(
                    id,
                    ResourceBuilders.ImageResource.Builder()
                        .setAndroidResourceByResId(ResourceBuilders.AndroidImageResourceByResId.Builder().setResourceId(res).build())
                        .build(),
                )
            }
        }
        .build()

    /** Opens the app; with a [route] the app opens that screen on top of Home. */
    private fun open(context: Context, route: String?): Clickable = Clickable.Builder()
        .setId(route ?: "app")
        .setOnClick(
            ActionBuilders.LaunchAction.Builder()
                .setAndroidActivity(
                    ActionBuilders.AndroidActivity.Builder()
                        .setPackageName(context.packageName)
                        .setClassName(WearMainActivity::class.java.name)
                        .apply {
                            if (route != null) {
                                addKeyToExtraMapping(
                                    StartRoute.EXTRA,
                                    ActionBuilders.AndroidStringExtra.Builder().setValue(route).build(),
                                )
                            }
                        }
                        .build(),
                )
                .build(),
        )
        .build()

    fun build(
        context: Context,
        device: DeviceParameters,
        glance: WatchGlance,
        status: WatchLineStatus,
    ): LayoutElement = materialScope(context, device) {
        val needsPhone = status == WatchLineStatus.NEEDS_PAIRING || status == WatchLineStatus.UNPAIRED
        if (needsPhone) {
            primaryLayout(
                titleSlot = { text(context.getString(R.string.wear_tile_label).layoutString) },
                mainSlot = {
                    text(
                        context.getString(R.string.wear_pair_from_phone_title).layoutString,
                        typography = Typography.BODY_MEDIUM,
                        maxLines = 3,
                    )
                },
                // Tapping the tile opens the app, which shows how to pair.
                onClick = open(context, null),
            )
        } else {
            primaryLayout(
                titleSlot = { text(context.getString(R.string.wear_tile_label).layoutString) },
                // The three counts only. A line for the last missed call no longer fits under them on a
                // 192 dp round at any font size (it blanked the whole slot); Recents shows it instead.
                mainSlot = {
                    buttonGroup {
                        buttonGroupItem { count(context, StartRoute.VOICEMAIL, glance.unreadVoicemail, R.string.wear_tile_voicemail, "ic_tile_voicemail") }
                        buttonGroupItem { count(context, StartRoute.RECENTS, glance.missedCalls, R.string.wear_tile_missed, "ic_tile_missed") }
                        buttonGroupItem { count(context, StartRoute.MESSAGES, glance.unreadMessages, R.string.wear_tile_messages, "ic_tile_messages") }
                    }
                },
                bottomSlot = {
                    textEdgeButton(
                        onClick = open(context, StartRoute.KEYPAD),
                        labelContent = { text(context.getString(R.string.wear_home_keypad).layoutString) },
                    )
                },
            )
        }
    }

    /** A round count that opens its screen, with its icon underneath and its name as the spoken label. */
    private fun androidx.wear.protolayout.material3.MaterialScope.count(
        context: Context,
        route: String,
        value: Int,
        label: Int,
        iconId: String,
    ): LayoutElement = LayoutElementBuilders.Column.Builder()
        .setHorizontalAlignment(LayoutElementBuilders.HORIZONTAL_ALIGN_CENTER)
        .addContent(
            textButton(
                onClick = open(context, route),
                labelContent = { text("$value".layoutString, typography = Typography.TITLE_MEDIUM) },
                modifier = LayoutModifier.contentDescription(
                    context.getString(R.string.wear_shortcut_badge_description, context.getString(label), value),
                ),
            ),
        )
        .addContent(
            icon(
                iconId,
                width = dp(COUNT_ICON_DP),
                height = dp(COUNT_ICON_DP),
                tintColor = colorScheme.onSurfaceVariant,
            ),
        )
        .build()

    private const val COUNT_ICON_DP = 18f
}
