package com.bmshud.app.location

/**
 * 定位注册可能由服务线程更新，而系统会在主线程回调 Provider 状态。
 * 始终发布不可变快照，避免一边遍历、一边 clear 导致 ConcurrentModificationException。
 */
internal class ProviderRegistry {
    @Volatile
    private var providers: Set<String> = emptySet()

    fun replace(values: Collection<String>) {
        providers = values.toSet()
    }

    fun clear() {
        providers = emptySet()
    }

    fun snapshot(): Set<String> = providers
}
