package com.example.headseticonpatch;

import android.content.SharedPreferences;

/**
 * 每次调用都向框架要一份最新快照。
 *
 * RemotePreferences 是快照式实现：构造时把整个 map 拷到本地，之后不会再刷新。
 * 所以不能长期持有同一个实例，必须在每次连接时重新获取。
 */
interface RemotePrefsProvider {

    SharedPreferences get() throws Throwable;
}
