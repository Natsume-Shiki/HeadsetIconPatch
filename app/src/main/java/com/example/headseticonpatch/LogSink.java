package com.example.headseticonpatch;

/** 解耦日志出口：控制器不直接依赖具体的 Xposed API。 */
interface LogSink {

    void log(String message);

    void log(String message, Throwable throwable);
}
