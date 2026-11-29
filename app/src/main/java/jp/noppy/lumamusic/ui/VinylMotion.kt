package jp.noppy.lumamusic.ui

private const val NanosPerRevolution = 1_800_000_000.0  // 33 1/3 rpm

internal fun advanceVinylRotation(angle: Float, elapsedNanos: Long): Float =
    ((angle + 360.0 * elapsedNanos / NanosPerRevolution) % 360.0).toFloat()

internal fun vinylPhase(progress: Float, start: Float, end: Float): Float {
    val t = ((progress - start) / (end - start)).coerceIn(0f, 1f)
    return t * t * (3f - 2f * t)
}

internal fun tonearmSweep(progress: Float): Float = vinylPhase(progress, .12f, .78f)

internal fun tonearmLift(progress: Float): Float =
    vinylPhase(progress, 0f, .2f) * (1f - vinylPhase(progress, .7f, 1f))

internal data class VinylRecord<T>(val mediaId: String?, val content: T, val transition: Long = 0)

internal data class VinylExchange<T>(
    val current: VinylRecord<T>,
    val outgoing: VinylRecord<T>? = null,
    val generation: Long = 0,
    val backward: Boolean = false,
) {
    fun show(next: VinylRecord<T>, animate: Boolean, backward: Boolean = false): VinylExchange<T> {
        if (!animate || next.mediaId == null || current.mediaId == null) {
            return if (next == current && outgoing == null) this else copy(current = next, outgoing = null)
        }
        if (next == current) return this
        // Metadata can update the arriving disc without starting another exchange.
        val trackChanged = next.mediaId != current.mediaId || next.transition != current.transition
        return if (trackChanged && (outgoing == null || backward != this.backward)) {
            copy(current = next, outgoing = current, generation = generation + 1, backward = backward)
        } else copy(current = next)
    }

    fun outgoingX(progress: Float): Float = (if (backward) 1.22f else -1.22f) * vinylPhase(progress, .24f, .68f)

    fun incomingX(progress: Float): Float = (if (backward) -1.26f else 1.26f) * (1f - vinylPhase(progress, .40f, .92f))

    fun finish(generation: Long): VinylExchange<T> =
        if (this.generation == generation && outgoing != null) copy(outgoing = null) else this
}
