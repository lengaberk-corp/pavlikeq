package com.pavlikeq.equalizer.ui

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.pavlikeq.equalizer.R
import com.pavlikeq.equalizer.data.AutoEqProfileType
import com.pavlikeq.equalizer.data.BackupConflictStrategy
import com.pavlikeq.equalizer.data.FormFactor
import com.pavlikeq.equalizer.data.PreampOrigin
import com.pavlikeq.equalizer.dsp.DspHealth
import com.pavlikeq.equalizer.dsp.EqPreset
import com.pavlikeq.equalizer.dsp.FilterType
import com.pavlikeq.equalizer.dsp.LatencyMode
import com.pavlikeq.equalizer.interception.AppRuleMode
import com.pavlikeq.equalizer.interception.ShizukuHelper
import com.pavlikeq.equalizer.routing.AudioOutputType

internal fun FilterType.labelRes(): Int = when (this) {
    FilterType.PEAKING -> R.string.filter_peaking
    FilterType.LOW_SHELF -> R.string.filter_low_shelf
    FilterType.HIGH_SHELF -> R.string.filter_high_shelf
    FilterType.LOW_PASS -> R.string.filter_low_pass
    FilterType.HIGH_PASS -> R.string.filter_high_pass
    FilterType.BAND_PASS -> R.string.filter_band_pass
    FilterType.NOTCH -> R.string.filter_notch
}

@Composable
internal fun FilterType.localizedName(): String = stringResource(labelRes())

internal fun FilterType.localizedName(context: Context): String = context.getString(labelRes())

internal fun EqPreset.labelRes(): Int = when (this) {
    EqPreset.FLAT -> R.string.preset_flat
    EqPreset.BASS_BOOST -> R.string.preset_bass_boost
    EqPreset.BASS_REDUCE -> R.string.preset_bass_cut
    EqPreset.VOCAL_BOOST -> R.string.preset_vocal
    EqPreset.TREBLE_BOOST -> R.string.preset_treble_boost
    EqPreset.ROCK -> R.string.preset_rock
    EqPreset.ELECTRONIC -> R.string.preset_electronic
    EqPreset.ACOUSTIC -> R.string.preset_acoustic
}

@Composable
internal fun EqPreset.localizedName(): String = stringResource(labelRes())

internal fun LatencyMode.labelRes(): Int = when (this) {
    LatencyMode.FREQUENCY_RESOLUTION -> R.string.latency_freq_name
    LatencyMode.TIME_RESOLUTION -> R.string.latency_time_name
}

internal fun LatencyMode.descRes(): Int = when (this) {
    LatencyMode.FREQUENCY_RESOLUTION -> R.string.latency_freq_desc
    LatencyMode.TIME_RESOLUTION -> R.string.latency_time_desc
}

@Composable
internal fun LatencyMode.localizedName(): String = stringResource(labelRes())

@Composable
internal fun LatencyMode.localizedDesc(): String = stringResource(descRes())

internal fun BackupConflictStrategy.labelRes(): Int = when (this) {
    BackupConflictStrategy.SKIP_EXISTING -> R.string.backup_strategy_skip
    BackupConflictStrategy.OVERWRITE_EXISTING -> R.string.backup_strategy_overwrite
    BackupConflictStrategy.RENAME_CONFLICTS -> R.string.backup_strategy_rename
}

@Composable
internal fun BackupConflictStrategy.localizedName(): String = stringResource(labelRes())

internal fun AudioOutputType.labelRes(): Int = when (this) {
    AudioOutputType.SPEAKER -> R.string.output_speaker
    AudioOutputType.WIRED_HEADPHONES -> R.string.output_wired
    AudioOutputType.BLUETOOTH_A2DP -> R.string.output_bluetooth
    AudioOutputType.USB_HEADSET -> R.string.output_usb
    AudioOutputType.OTHER -> R.string.output_other
}

@Composable
internal fun AudioOutputType.localizedName(): String = stringResource(labelRes())

internal fun FormFactor.labelRes(): Int = when (this) {
    FormFactor.IN_EAR -> R.string.form_in_ear
    FormFactor.OVER_EAR -> R.string.form_over_ear
    FormFactor.ON_EAR -> R.string.form_on_ear
    FormFactor.EARBUD -> R.string.form_earbud
    FormFactor.UNKNOWN -> R.string.value_unknown
}

internal fun FormFactor.localizedName(context: Context): String = context.getString(labelRes())

@Composable
internal fun FormFactor.localizedName(): String = stringResource(labelRes())

internal fun AutoEqProfileType.labelRes(): Int = when (this) {
    AutoEqProfileType.GRAPHIC_32 -> R.string.autoeq_type_graphic32
    AutoEqProfileType.GRAPHIC_127 -> R.string.autoeq_type_graphic127
    AutoEqProfileType.PARAMETRIC -> R.string.autoeq_type_parametric
    AutoEqProfileType.HYBRID -> R.string.autoeq_type_hybrid
}

internal fun AutoEqProfileType.localizedName(context: Context): String = context.getString(labelRes())

@Composable
internal fun AutoEqProfileType.localizedName(): String = stringResource(labelRes())

internal fun PreampOrigin.labelRes(): Int = when (this) {
    PreampOrigin.UPSTREAM_EXPLICIT -> R.string.preamp_origin_explicit
    PreampOrigin.DERIVED_FROM_PEAK -> R.string.preamp_origin_derived
    PreampOrigin.NONE -> R.string.preamp_origin_none
}

@Composable
internal fun PreampOrigin.localizedName(): String = stringResource(labelRes())

internal fun AppRuleMode.labelRes(): Int = when (this) {
    AppRuleMode.ALLOW -> R.string.per_app_rule_allow
    AppRuleMode.BYPASS -> R.string.per_app_rule_bypass
    AppRuleMode.BLOCK -> R.string.per_app_rule_block
}

@Composable
internal fun AppRuleMode.localizedName(): String = stringResource(labelRes())

internal fun ShizukuHelper.DumpTransport.labelRes(): Int = when (this) {
    ShizukuHelper.DumpTransport.NONE -> R.string.diag_transport_none
    ShizukuHelper.DumpTransport.USER_SERVICE -> R.string.diag_transport_user_service
    ShizukuHelper.DumpTransport.REFLECTION_FALLBACK -> R.string.diag_transport_reflection
    ShizukuHelper.DumpTransport.LOCAL_RUNTIME -> R.string.diag_transport_local
}

@Composable
internal fun DspHealth.localizedLabel(recoveringSessionCount: Int): String = when (this) {
    DspHealth.HEALTHY -> stringResource(R.string.diag_health_healthy)
    DspHealth.RECOVERING -> stringResource(R.string.diag_health_recovering, recoveringSessionCount)
    DspHealth.DEGRADED -> stringResource(R.string.diag_health_degraded)
}

@Composable
internal fun localizeBuiltInDeviceName(name: String): String = when (name) {
    "Speaker" -> stringResource(R.string.output_speaker)
    "Built-in Speaker" -> stringResource(R.string.output_builtin_speaker)
    "Wired Headphones (Generic)" -> stringResource(R.string.output_wired_generic)
    "Wired Headphones" -> stringResource(R.string.output_wired)
    "Bluetooth Audio" -> stringResource(R.string.output_bluetooth)
    "USB Audio" -> stringResource(R.string.output_usb)
    "Audio Output" -> stringResource(R.string.output_other)
    else -> name
}
