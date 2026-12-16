-keep class io.github.auconputer.app.data.** { *; }
-dontwarn okhttp3.**
-dontwarn okio.**

# PDFBox 仅改写页面文字及批注，图片交由系统渲染，不调用可选的 JPX 编解码器。
# AAR 已保留安全处理器的反射构造器和 documentinterchange 包。
# PDNumberTreeNode 通过反射按 COS 类型构造值，仅保留存活实现的对应构造器。
-keepclassmembers,allowoptimization class com.tom_roush.pdfbox.** implements com.tom_roush.pdfbox.pdmodel.common.COSObjectable {
    public <init>(com.tom_roush.pdfbox.cos.COSBase);
    public <init>(com.tom_roush.pdfbox.cos.COSDictionary);
    public <init>(com.tom_roush.pdfbox.cos.COSArray);
}
-dontwarn com.tom_roush.pdfbox.**
-dontwarn com.tom_roush.fontbox.**
-dontwarn com.tom_roush.harmony.**
-dontwarn org.bouncycastle.**
-dontwarn com.gemalto.jp2.JP2Decoder
-dontwarn com.gemalto.jp2.JP2Encoder
