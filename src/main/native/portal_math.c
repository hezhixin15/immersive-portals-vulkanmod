#include <jni.h>

extern int ip_portal_math_abi(void);
extern int ip_portal_compute_areas(
    const float *matrix,
    const double *bounds,
    unsigned long long count,
    double camera_x,
    double camera_y,
    double camera_z,
    int width,
    int height,
    float *areas
);

JNIEXPORT jint JNICALL Java_qouteall_imm_1ptl_core_render_renderer_RustPortalMath_abiVersion(
    JNIEnv *env, jclass cls
) {
    (void) env;
    (void) cls;
    return (jint) ip_portal_math_abi();
}

JNIEXPORT jint JNICALL Java_qouteall_imm_1ptl_core_render_renderer_RustPortalMath_computeAreasNative(
    JNIEnv *env, jclass cls, jfloatArray matrix, jdoubleArray bounds, jint count,
    jdouble camera_x, jdouble camera_y, jdouble camera_z,
    jint width, jint height, jfloatArray areas
) {
    (void) cls;
    if (!matrix || !bounds || !areas || count < 1 || count > 4 || width <= 0 || height <= 0) return 0;
    jsize matrix_len = (*env)->GetArrayLength(env, matrix);
    jsize bounds_len = (*env)->GetArrayLength(env, bounds);
    jsize areas_len = (*env)->GetArrayLength(env, areas);
    if (matrix_len < 16 || bounds_len < count * 6 || areas_len < count) return 0;

    // Only copy the active prefix. No Java array is pinned across the Rust call.
    jfloat m[16], output[4];
    jdouble boxes[24];
    (*env)->GetFloatArrayRegion(env, matrix, 0, 16, m);
    if ((*env)->ExceptionCheck(env)) return 0;
    (*env)->GetDoubleArrayRegion(env, bounds, 0, count * 6, boxes);
    if ((*env)->ExceptionCheck(env)) return 0;
    if (!ip_portal_compute_areas(m, boxes, (unsigned long long) count,
        camera_x, camera_y, camera_z, width, height, output)) return 0;
    (*env)->SetFloatArrayRegion(env, areas, 0, count, output);
    return (*env)->ExceptionCheck(env) ? 0 : 1;
}
