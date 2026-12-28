package cn.wutmate.ai

/** No model is distributed with this bridge. Loading is deferred until explicitly requested. */
object Native {
    init { System.loadLibrary("mate") }
    external fun infer(file: ByteArray, system: ByteArray, input: ByteArray, threads: Int, limit: Int, counts: IntArray): ByteArray?
    external fun stop()
    external fun release()
}
