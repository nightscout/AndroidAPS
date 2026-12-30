package app.aaps.implementation.notifications

import app.aaps.core.interfaces.notifications.AapsNotification
import app.aaps.core.interfaces.notifications.NotificationLevel

/** True when this card rings: it is urgent and it has a sound. A card that only vibrates also has a sound set. */
internal val AapsNotification.rings: Boolean get() = level == NotificationLevel.URGENT && sound != null

/**
 * The card that the user hears now, or null when no card rings.
 *
 * The phone plays one sound at a time, so this function selects one card. The player, Mute and Test all use this rule:
 *
 * 1. A card that breaks through Do Not Disturb (urgent low) is first. Before #5702 a newer alarm took the sound from
 *    it. With the override off, the phone then only vibrated while BG was still urgently low.
 * 2. A card with a sound is before a card that only vibrates. A second alarm must not make the phone quiet (#5702).
 * 3. The newest card is before the older cards. When two cards have the same time, the card that is first in the list
 *    has the sound. So an alarm keeps its sound while a new card replaces its old card.
 */
internal fun List<AapsNotification>.soundingCard(): AapsNotification? =
    filter { it.rings }.maxWithOrNull(compareBy({ it.breakThroughDnd }, { !it.vibrateOnly }, { it.date }))
