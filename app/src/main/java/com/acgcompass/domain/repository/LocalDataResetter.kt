package com.acgcompass.domain.repository

import java.io.IOException

interface LocalDataResetter {
    /**
     * 删除本机的全部数据（记录、设置、登录状态、缓存、自动备份、闪退记录），成功后重启应用、回到首次使用。
     * 有一部分没删掉时不重启，抛 [LocalDataResetException]。
     */
    suspend fun reset()
}

/** 清除本地数据没有做完：[parts] 是没删掉的部分（给用户看的说法）。 */
class LocalDataResetException(val parts: List<String>) : IOException("没删掉：" + parts.joinToString("、"))
