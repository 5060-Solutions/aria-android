package com.solutions5060.aria.wear.glance

import android.app.PendingIntent
import android.content.Intent
import android.graphics.drawable.Icon
import androidx.wear.watchface.complications.data.ComplicationData
import androidx.wear.watchface.complications.data.ComplicationText
import androidx.wear.watchface.complications.data.ComplicationType
import androidx.wear.watchface.complications.data.MonochromaticImage
import androidx.wear.watchface.complications.data.PlainComplicationText
import androidx.wear.watchface.complications.data.RangedValueComplicationData
import androidx.wear.watchface.complications.data.ShortTextComplicationData
import androidx.wear.watchface.complications.data.SmallImage
import androidx.wear.watchface.complications.data.SmallImageComplicationData
import androidx.wear.watchface.complications.data.SmallImageType
import androidx.wear.watchface.complications.datasource.ComplicationRequest
import androidx.wear.watchface.complications.datasource.SuspendingComplicationDataSourceService
import com.solutions5060.aria.wear.R
import com.solutions5060.aria.wear.WearMainActivity
import com.solutions5060.aria.wear.status.WatchStatus
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Voicemail plus missed calls, from the stored glance only; the system asks on its own schedule. */
class AriaComplicationService : SuspendingComplicationDataSourceService() {

    override fun getPreviewData(type: ComplicationType): ComplicationData? = build(type, WatchGlance(2, 1, 0))

    override suspend fun onComplicationRequest(request: ComplicationRequest): ComplicationData? {
        // The account and the glance are read from disk, off the main thread.
        val glance = withContext(Dispatchers.IO) {
            WatchStatus.refresh(this@AriaComplicationService)
            if (WatchStatus.needsSetup(WatchStatus.current.value)) WatchGlance(0, 0, 0) else PrefsGlanceStore(this@AriaComplicationService).load()
        }
        return build(request.complicationType, glance)
    }

    private fun build(type: ComplicationType, glance: WatchGlance): ComplicationData? {
        val description = PlainComplicationText.Builder(GlanceText.contentDescription(this, glance)).build()
        val label = getString(R.string.wear_complication_label)
        val icon = Icon.createWithResource(this, R.drawable.ic_aria_complication)
        val tap = PendingIntent.getActivity(
            this,
            0,
            Intent(this, WearMainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val total = glance.unreadVoicemail + glance.missedCalls
        return when (type) {
            ComplicationType.SHORT_TEXT -> ShortTextComplicationData.Builder(
                text = PlainComplicationText.Builder(GlanceText.short(glance).ifEmpty { "0" }).build(),
                contentDescription = description,
            )
                .setTitle(PlainComplicationText.Builder(label).build())
                .setMonochromaticImage(MonochromaticImage.Builder(icon).build())
                .setTapAction(tap)
                .build()

            ComplicationType.RANGED_VALUE -> RangedValueComplicationData.Builder(
                value = total.coerceIn(0, RANGE_MAX).toFloat(),
                min = 0f,
                max = RANGE_MAX.toFloat(),
                contentDescription = description,
            )
                .setText(PlainComplicationText.Builder(GlanceText.short(glance).ifEmpty { "0" }).build())
                .setMonochromaticImage(MonochromaticImage.Builder(icon).build())
                .setTapAction(tap)
                .build()

            ComplicationType.SMALL_IMAGE -> SmallImageComplicationData.Builder(
                smallImage = SmallImage.Builder(icon, SmallImageType.ICON).build(),
                contentDescription = description,
            )
                .setTapAction(tap)
                .build()

            else -> null
        }
    }

    private companion object {
        const val RANGE_MAX = 10
    }
}
