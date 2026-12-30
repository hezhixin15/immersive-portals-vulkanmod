//! Batch screen-area calculation for the Vulkan portal image cache.
//! The Java implementation is kept as a portable fallback.

const MAX_PORTALS: usize = 4;

// Match JOML's default non-fused dot product order. The Java caller handles FMA mode.
// Project the four XY corners of each Z face together on the baseline x86-64 SSE target.
fn project(m: &[f32; 16], b: &[f64], camera: [f64; 3], w: f32, h: f32) -> f32 {
    use std::arch::x86_64::*;
    let rel = |i: usize| (b[i] - camera[i % 3]) as f32;
    // SAFETY: SSE is part of x86-64. All operations are register-only.
    unsafe {
        let x = _mm_set_ps(rel(3), rel(0), rel(3), rel(0));
        let y = _mm_set_ps(rel(4), rel(4), rel(1), rel(1));
        let mut lo_x = _mm_set1_ps(w);
        let mut hi_x = _mm_setzero_ps();
        let mut lo_y = _mm_set1_ps(h);
        let mut hi_y = _mm_setzero_ps();
        let half = _mm_set1_ps(0.5);
        for z in [rel(2), rel(5)] {
            let row = |i: usize| {
                let t = _mm_set1_ps(m[i + 8] * z + m[i + 12]);
                _mm_add_ps(
                    _mm_mul_ps(_mm_set1_ps(m[i]), x),
                    _mm_add_ps(_mm_mul_ps(_mm_set1_ps(m[i + 4]), y), t),
                )
            };
            let pw = row(3);
            if _mm_movemask_ps(_mm_cmpgt_ps(pw, _mm_set1_ps(1e-4))) != 15 {
                return w * h;
            }
            let screen = |v, size| {
                _mm_mul_ps(
                    _mm_add_ps(_mm_mul_ps(_mm_div_ps(v, pw), half), half),
                    _mm_set1_ps(size),
                )
            };
            let sx = screen(row(0), w);
            let sy = screen(row(1), h);
            lo_x = _mm_min_ps(lo_x, sx);
            lo_y = _mm_min_ps(lo_y, sy);
            hi_x = _mm_max_ps(hi_x, sx);
            hi_y = _mm_max_ps(hi_y, sy);
        }
        let min = |v| {
            let a = _mm_min_ps(v, _mm_movehl_ps(v, v));
            _mm_cvtss_f32(_mm_min_ss(a, _mm_shuffle_ps::<0x55>(a, a)))
        };
        let max = |v| {
            let a = _mm_max_ps(v, _mm_movehl_ps(v, v));
            _mm_cvtss_f32(_mm_max_ss(a, _mm_shuffle_ps::<0x55>(a, a)))
        };
        (max(hi_x).min(w) - min(lo_x).max(0.0)).max(0.0)
            * (max(hi_y).min(h) - min(lo_y).max(0.0)).max(0.0)
    }
}

#[unsafe(no_mangle)]
pub extern "C" fn ip_portal_math_abi() -> i32 {
    1
}

/// # Safety
/// `matrix` has 16 f32 values, `bounds` has `count * 6` f64 values, and `areas` has `count`
/// f32 values. The JNI shim checks these conditions before calling this function.
#[unsafe(no_mangle)]
pub unsafe extern "C" fn ip_portal_compute_areas(
    matrix: *const f32,
    bounds: *const f64,
    count: usize,
    camera_x: f64,
    camera_y: f64,
    camera_z: f64,
    width: i32,
    height: i32,
    areas: *mut f32,
) -> i32 {
    if matrix.is_null()
        || bounds.is_null()
        || areas.is_null()
        || count == 0
        || count > MAX_PORTALS
        || width <= 0
        || height <= 0
    {
        return 0;
    }

    let matrix = unsafe { &*(matrix as *const [f32; 16]) };
    let bounds = unsafe { std::slice::from_raw_parts(bounds, count * 6) };
    let areas = unsafe { std::slice::from_raw_parts_mut(areas, count) };
    for (area, b) in areas.iter_mut().zip(bounds.chunks_exact(6)) {
        *area = project(
            matrix,
            b,
            [camera_x, camera_y, camera_z],
            width as f32,
            height as f32,
        );
    }
    1
}
