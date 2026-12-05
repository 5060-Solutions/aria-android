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
import androidx.wear.protolayout.types.layoutString
import com.solutions5060.aria.wear.R
import com.solutions5060.aria.wear.WearMainActivity
import com.solutions5060.aria.wear.status.WatchLineStatus
import com.solutions5060.aria.wear.ui.StartRoute

/** The tile: three counts that open their screens, and the keypad. */
object AriaTileLayout {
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
                mainSlot = {
                    buttonGroup {
                        buttonGroupItem { count(context, StartRoute.VOICEMAIL, glance.unreadVoicemail, R.string.wear_tile_voicemail) }
                        buttonGroupItem { count(context, StartRoute.RECENTS, glance.missedCalls, R.string.wear_tile_missed) }
                        buttonGroupItem { count(context, StartRoute.MESSAGES, glance.unreadMessages, R.string.wear_tile_messages) }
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

    /** A round count that opens its screen, with its name underneath. */
    private fun androidx.wear.protolayout.material3.MaterialScope.count(
        context: Context,
        route: String,
        value: Int,
        label: Int,
    ): LayoutElement = LayoutElementBuilders.Column.Builder()
        .setHorizontalAlignment(LayoutElementBuilders.HORIZONTAL_ALIGN_CENTER)
        .addContent(
            textButton(
                onClick = open(context, route),
                labelContent = { text("$value".layoutString, typography = Typography.TITLE_MEDIUM) },
            ),
        )
        .addContent(text(context.getString(label).layoutString, typography = Typography.BODY_EXTRA_SMALL, maxLines = 1))
        .build()
}
