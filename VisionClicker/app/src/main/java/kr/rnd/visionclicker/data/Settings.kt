package kr.rnd.visionclicker.data

import android.content.Context
import kr.rnd.visionclicker.engine.EngineConfig
import kr.rnd.visionclicker.engine.RunMode

class Settings(ctx: Context) {
    private val p = ctx.getSharedPreferences("settings", Context.MODE_PRIVATE)

    var consentAccepted: Boolean
        get() = p.getBoolean("consent", false)
        set(v) = p.edit().putBoolean("consent", v).apply()

    fun load(): EngineConfig {
        val d = EngineConfig()
        return EngineConfig(
            mode = runCatching { RunMode.valueOf(p.getString("mode", d.mode.name)!!) }.getOrDefault(d.mode),
            maxCycles = p.getInt("maxCycles", d.maxCycles),
            maxRetries = p.getInt("maxRetries", d.maxRetries),
            searchTimeoutSec = p.getInt("searchTimeoutSec", d.searchTimeoutSec),
            pollIntervalMs = p.getLong("pollIntervalMs", d.pollIntervalMs),
            verifyDelayMs = p.getLong("verifyDelayMs", d.verifyDelayMs),
            dedupeWindowMs = p.getLong("dedupeWindowMs", d.dedupeWindowMs),
            allowedPackages = p.getStringSet("allowedPackages", emptySet())!!.toSet(),
        )
    }

    fun save(c: EngineConfig) {
        p.edit()
            .putString("mode", c.mode.name)
            .putInt("maxCycles", c.maxCycles.coerceIn(1, 1000))
            .putInt("maxRetries", c.maxRetries.coerceIn(0, 10))
            .putInt("searchTimeoutSec", c.searchTimeoutSec.coerceIn(3, 600))
            .putLong("pollIntervalMs", c.pollIntervalMs.coerceIn(100, 5000))
            .putLong("verifyDelayMs", c.verifyDelayMs.coerceIn(200, 10000))
            .putLong("dedupeWindowMs", c.dedupeWindowMs.coerceIn(0, 60000))
            .putStringSet("allowedPackages", c.allowedPackages)
            .apply()
    }
}
