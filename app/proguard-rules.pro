# Called by name from Rust and from the Shizuku server process.
-keep class app.fuckchanger.audio.Engine { *; }
-keep class app.fuckchanger.mic.VirtualMicService { <init>(...); }
-keep class app.fuckchanger.mic.IVirtualMic* { *; }
# Called by name from the ONNX Runtime library.
-keep class ai.onnxruntime.** { *; }
