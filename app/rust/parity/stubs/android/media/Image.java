package android.media;
/** Ujian hos: Image YUV dengan jarak baris/piksel sebenar. */
public abstract class Image {
    public abstract static class Plane {
        public abstract int getRowStride();
        public abstract int getPixelStride();
        public abstract java.nio.ByteBuffer getBuffer();
    }
    public abstract Plane[] getPlanes();
}
