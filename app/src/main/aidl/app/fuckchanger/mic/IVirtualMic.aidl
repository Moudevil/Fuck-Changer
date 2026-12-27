package app.fuckchanger.mic;

interface IVirtualMic {
    /** Shizuku calls this transaction to end the process. */
    void destroy() = 16777114;

    /** Returns null on success, otherwise what went wrong. */
    String start(in float[] params) = 1;
    void stop() = 2;
    void setParams(in float[] params) = 3;
    Bundle status() = 4;
}
