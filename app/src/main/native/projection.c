#include <jni.h>
#include <arm_neon.h>

// Turbo validates the 16 x 1024 x 768 head at load time. Pin it only for one projection.
JNIEXPORT void JNICALL Java_vn_readit_Turbo_project(JNIEnv *env, jclass cls, jfloatArray weights,
        jint channel, jfloatArray input, jfloatArray output) {
    float x[768], y[1024];
    (*env)->GetFloatArrayRegion(env, input, 0, 768, x);
    if ((*env)->ExceptionCheck(env)) return;
    const float *base = (*env)->GetPrimitiveArrayCritical(env, weights, NULL);
    if (!base) return;
    const float *w = base + channel * 1024 * 768;
    for (int row = 0; row < 1024; ++row, w += 768) {
        float32x4_t a = vdupq_n_f32(0), b = a, c = a, d = a;
        for (int i = 0; i < 768; i += 16) {
            a = vfmaq_f32(a, vld1q_f32(x+i), vld1q_f32(w+i));
            b = vfmaq_f32(b, vld1q_f32(x+i+4), vld1q_f32(w+i+4));
            c = vfmaq_f32(c, vld1q_f32(x+i+8), vld1q_f32(w+i+8));
            d = vfmaq_f32(d, vld1q_f32(x+i+12), vld1q_f32(w+i+12));
        }
        y[row] = vaddvq_f32(vaddq_f32(vaddq_f32(a, b), vaddq_f32(c, d)));
    }
    (*env)->ReleasePrimitiveArrayCritical(env, weights, (void *)base, JNI_ABORT);
    (*env)->SetFloatArrayRegion(env, output, 0, 1024, y);
}
