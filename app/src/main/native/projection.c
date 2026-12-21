#include <jni.h>
#include <stddef.h>
#include <arm_neon.h>

#define HIDDEN 768u
#define AUDIO_VOCAB 1024u
#define ROW_FLOATS (AUDIO_VOCAB * HIDDEN)
#define ROW_BYTES (ROW_FLOATS * sizeof(float))

static void throw_illegal(JNIEnv *env, const char *message) {
    jclass type = (*env)->FindClass(env, "java/lang/IllegalArgumentException");
    if (type != NULL) (*env)->ThrowNew(env, type, message);
}

// Turbo validates the 16 x 1024 x 768 head at load time. The weights are a memory-mapped
// direct ByteBuffer; validate every argument before reading or writing.
JNIEXPORT void JNICALL Java_vn_readit_Turbo_project(JNIEnv *env, jclass cls, jobject weights,
        jint channel, jfloatArray input, jfloatArray output) {
    (void) cls;
    if (input == NULL || output == NULL) {
        throw_illegal(env, "input and output must not be null");
        return;
    }
    if ((*env)->GetArrayLength(env, input) < (jsize) HIDDEN) {
        throw_illegal(env, "input must contain at least 768 floats");
        return;
    }
    if ((*env)->GetArrayLength(env, output) < (jsize) AUDIO_VOCAB) {
        throw_illegal(env, "output must contain at least 1024 floats");
        return;
    }
    if (channel < 0) {
        throw_illegal(env, "channel must not be negative");
        return;
    }
    if (weights == NULL) {
        throw_illegal(env, "weights must be a direct ByteBuffer");
        return;
    }
    jlong capacity = (*env)->GetDirectBufferCapacity(env, weights);
    if (capacity < 0 || (size_t) capacity < ROW_BYTES) {
        throw_illegal(env, "weights must be a direct ByteBuffer of at least one channel");
        return;
    }
    size_t channels = (size_t) capacity / ROW_BYTES;
    if ((size_t) channel >= channels) {
        throw_illegal(env, "channel is outside the weights buffer");
        return;
    }
    float *base = (float *) (*env)->GetDirectBufferAddress(env, weights);
    if (base == NULL) {
        throw_illegal(env, "weights must be a direct ByteBuffer");
        return;
    }
    float x[HIDDEN], y[AUDIO_VOCAB];
    (*env)->GetFloatArrayRegion(env, input, 0, (jsize) HIDDEN, x);
    if ((*env)->ExceptionCheck(env)) return;
    const float *w = base + (size_t) channel * ROW_FLOATS;
    for (size_t row = 0; row < AUDIO_VOCAB; ++row, w += HIDDEN) {
        float32x4_t a = vdupq_n_f32(0), b = a, c = a, d = a;
        for (size_t i = 0; i < HIDDEN; i += 16) {
            a = vfmaq_f32(a, vld1q_f32(x + i), vld1q_f32(w + i));
            b = vfmaq_f32(b, vld1q_f32(x + i + 4), vld1q_f32(w + i + 4));
            c = vfmaq_f32(c, vld1q_f32(x + i + 8), vld1q_f32(w + i + 8));
            d = vfmaq_f32(d, vld1q_f32(x + i + 12), vld1q_f32(w + i + 12));
        }
        y[row] = vaddvq_f32(vaddq_f32(vaddq_f32(a, b), vaddq_f32(c, d)));
    }
    (*env)->SetFloatArrayRegion(env, output, 0, (jsize) AUDIO_VOCAB, y);
}
