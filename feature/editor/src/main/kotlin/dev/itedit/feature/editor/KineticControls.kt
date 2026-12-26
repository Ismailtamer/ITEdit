package dev.itedit.feature.editor

import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import dev.itedit.core.project.ArabicText
import dev.itedit.core.project.KineticDir
import dev.itedit.core.project.KineticEase
import dev.itedit.core.project.KineticFx
import dev.itedit.core.project.KineticKind
import dev.itedit.core.project.KineticLoop
import dev.itedit.core.project.KineticOrder
import dev.itedit.core.project.KineticUnit

/**
 * Every control of kinetic typography: the motion, what moves (words, letters, lines), start order, where from,
 * easing, speed, stagger, distance, start size, rotation, overshoot, fade, randomness, outro, speech sync (captions)
 * and the looping motion with its own amount and speed. Sliders update the preview live and save on release.
 */
@Composable
internal fun KineticControls(
    k: KineticFx, arabic: Boolean, speechSync: Boolean,
    onLive: (KineticFx) -> Unit, onSet: (KineticFx) -> Unit, onDone: () -> Unit,
) {
    Label("Kinetic typography")
    Chips { for (m in KineticKind.entries) FilterChip(selected = k.kind == m, onClick = { onSet(k.copy(kind = m)) }, label = { Text(m.label) }) }
    if (k.kind != KineticKind.NONE) {
        Text("Moves", style = MaterialTheme.typography.labelLarge)
        Chips { for (u in KineticUnit.entries) FilterChip(selected = k.unit == u, onClick = { onSet(k.copy(unit = u)) }, label = { Text(u.label) }) }
        if (arabic && k.unit == KineticUnit.LETTER && k.kind != KineticKind.WRITE) {
            Text("Arabic moves whole words so the letters stay joined. Write-on reveals letter by letter.", style = MaterialTheme.typography.bodySmall)
        }
        Text("Order", style = MaterialTheme.typography.labelLarge)
        Chips { for (o in KineticOrder.entries) FilterChip(selected = k.order == o, onClick = { onSet(k.copy(order = o)) }, label = { Text(o.label) }) }
        if (k.kind == KineticKind.RISE || k.kind == KineticKind.DROP || k.kind == KineticKind.SLIDE) {
            Text("Comes from", style = MaterialTheme.typography.labelLarge)
            Chips { for (d in KineticDir.entries) FilterChip(selected = k.dir == d, onClick = { onSet(k.copy(dir = d)) }, label = { Text(d.label) }) }
        }
        Text("Easing", style = MaterialTheme.typography.labelLarge)
        Chips { for (e in KineticEase.entries) FilterChip(selected = k.ease == e, onClick = { onSet(k.copy(ease = e)) }, label = { Text(e.label) }) }
        ValueSlider("Speed", k.speed, 0.2f..4f, { "%.1fx".format(it) }, { onLive(k.copy(speed = it)) }, onDone)
        if (!(speechSync && k.syncToSpeech)) ValueSlider("Stagger", k.stagger, 0f..2f, ::percent, { onLive(k.copy(stagger = it)) }, onDone)
        if (k.kind == KineticKind.RISE || k.kind == KineticKind.DROP || k.kind == KineticKind.SLIDE || k.kind == KineticKind.TRACK || k.kind == KineticKind.WRITE) {
            ValueSlider("Distance", k.distance, 0f..3f, ::percent, { onLive(k.copy(distance = it)) }, onDone)
        }
        if (k.kind == KineticKind.ZOOM || k.kind == KineticKind.SPIN) {
            ValueSlider("Start size", k.startScale, 0f..4f, ::percent, { onLive(k.copy(startScale = it)) }, onDone)
        }
        if (k.kind == KineticKind.SPIN || k.kind == KineticKind.TURN || k.kind == KineticKind.TUMBLE) {
            ValueSlider("Rotation", k.rotation, 0f..360f, { "${it.toInt()}°" }, { onLive(k.copy(rotation = it)) }, onDone, scale = 1f)
        }
        if (k.ease == KineticEase.BACK || k.ease == KineticEase.ELASTIC) {
            ValueSlider("Overshoot", k.overshoot, 0f..3f, ::percent, { onLive(k.copy(overshoot = it)) }, onDone)
        }
        ValueSlider("Randomness", k.randomness, 0f..1f, ::percent, { onLive(k.copy(randomness = it)) }, onDone)
        Chips {
            FilterChip(selected = k.fade, onClick = { onSet(k.copy(fade = !k.fade)) }, label = { Text("Fade in") })
            FilterChip(selected = k.outro, onClick = { onSet(k.copy(outro = !k.outro)) }, label = { Text("Move out at the end") })
            if (speechSync) FilterChip(selected = k.syncToSpeech, onClick = { onSet(k.copy(syncToSpeech = !k.syncToSpeech)) }, label = { Text("Sync to speech") })
        }
    }
    Text("Loop", style = MaterialTheme.typography.labelLarge)
    Chips { for (l in KineticLoop.entries) FilterChip(selected = k.loop == l, onClick = { onSet(k.copy(loop = l)) }, label = { Text(l.label) }) }
    if (k.loop != KineticLoop.NONE) {
        ValueSlider("Loop amount", k.loopAmount, 0f..2f, ::percent, { onLive(k.copy(loopAmount = it)) }, onDone)
        ValueSlider("Loop speed", k.loopSpeed, 0.2f..4f, { "%.1fx".format(it) }, { onLive(k.copy(loopSpeed = it)) }, onDone)
        if (k.kind == KineticKind.NONE) {
            Text("Moves", style = MaterialTheme.typography.labelLarge)
            Chips { for (u in KineticUnit.entries) FilterChip(selected = k.unit == u, onClick = { onSet(k.copy(unit = u)) }, label = { Text(u.label) }) }
        }
    }
}
