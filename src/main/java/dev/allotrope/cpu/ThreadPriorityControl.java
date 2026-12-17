package dev.allotrope.cpu;

import dev.allotrope.Allotrope;

/**
 * Coordinates OS thread priorities in singleplayer so the Render thread is never preempted by the Integrated Server
 * thread (which vanilla raises to priority 8) or by background ForkJoin/IO worker threads (vanilla priority 5).
 */
public final class ThreadPriorityControl {
    public static final int RENDER_PRIORITY = clamp(Integer.getInteger("allotrope.thread.render_prio", 9));
    public static final int SERVER_PRIORITY = clamp(Integer.getInteger("allotrope.thread.server_prio", 5));
    // Default 5 (normal): lowering ForkJoin workers to 3 (Win32 LOWEST) triggers EcoQoS throttling and slows startup by ~2-3x.
    public static final int WORKER_PRIORITY = clamp(Integer.getInteger("allotrope.thread.worker_prio", 5));

    private ThreadPriorityControl() {
    }

    private static int clamp(int p) {
        return Math.max(Thread.MIN_PRIORITY, Math.min(Thread.MAX_PRIORITY, p));
    }

    public static void applyCurrent(String role, int priority) {
        Thread t = Thread.currentThread();
        int prev = t.getPriority();
        if (prev != priority) {
            t.setPriority(priority);
            Allotrope.LOG.info("[thread_priority] {} ({}) priority {} -> {}", role, t.getName(), prev, priority);
        }
    }
}
