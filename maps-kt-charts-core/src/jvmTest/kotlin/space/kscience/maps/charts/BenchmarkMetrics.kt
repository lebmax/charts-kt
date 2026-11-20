package space.kscience.maps.charts

import java.lang.management.ManagementFactory

internal actual fun benchmarkAllocatedBytes(): Long {
    val bean = ManagementFactory.getThreadMXBean() as? com.sun.management.ThreadMXBean ?: return -1
    if (!bean.isThreadAllocatedMemorySupported) return -1
    bean.isThreadAllocatedMemoryEnabled = true
    return bean.getThreadAllocatedBytes(Thread.currentThread().id)
}

internal actual fun benchmarkGcCount(): Long = ManagementFactory.getGarbageCollectorMXBeans()
    .sumOf { it.collectionCount.coerceAtLeast(0) }

internal actual fun benchmarkRuntime(): String =
    "${System.getProperty("java.vm.name")} ${System.getProperty("java.version")} ${System.getProperty("os.name")} ${System.getProperty("os.arch")}"
