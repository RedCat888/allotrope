package dev.allotrope.mixin.thread_priority;

import dev.allotrope.cpu.ThreadPriorityControl;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ForkJoinPool;
import java.util.concurrent.ForkJoinWorkerThread;
import java.util.concurrent.ThreadFactory;
import net.minecraft.util.Util;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

@Mixin(Util.class)
public abstract class UtilWorkerPrioMixin {
    @Redirect(
            method = "makeExecutor",
            at = @At(
                    value = "NEW",
                    target = "(ILjava/util/concurrent/ForkJoinPool$ForkJoinWorkerThreadFactory;Ljava/lang/Thread$UncaughtExceptionHandler;Z)Ljava/util/concurrent/ForkJoinPool;"
            )
    )
    private static ForkJoinPool allotrope$lowPrioForkJoin(
            int parallelism,
            ForkJoinPool.ForkJoinWorkerThreadFactory factory,
            Thread.UncaughtExceptionHandler handler,
            boolean asyncMode
    ) {
        ForkJoinPool.ForkJoinWorkerThreadFactory wrapped = pool -> {
            ForkJoinWorkerThread t = factory.newThread(pool);
            if (t != null) {
                t.setPriority(ThreadPriorityControl.WORKER_PRIORITY);
            }
            return t;
        };
        return new ForkJoinPool(parallelism, wrapped, handler, asyncMode);
    }

    @Redirect(
            method = "makeIoExecutor",
            at = @At(
                    value = "INVOKE",
                    target = "Ljava/util/concurrent/Executors;newCachedThreadPool(Ljava/util/concurrent/ThreadFactory;)Ljava/util/concurrent/ExecutorService;"
            )
    )
    private static ExecutorService allotrope$lowPrioIoPool(ThreadFactory factory) {
        ThreadFactory wrapped = r -> {
            Thread t = factory.newThread(r);
            if (t != null) {
                t.setPriority(ThreadPriorityControl.WORKER_PRIORITY);
            }
            return t;
        };
        return Executors.newCachedThreadPool(wrapped);
    }
}
