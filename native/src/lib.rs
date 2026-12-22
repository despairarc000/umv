use std::ffi::c_void;

// SplitMix64 finalizer: deterministic ordering key for a shuffle session.
pub fn shuffle_key(id: i64, seed: i64) -> i64 {
    let mut z = (id as u64).wrapping_add(seed as u64);
    z = (z ^ (z >> 30)).wrapping_mul(0xbf58476d1ce4e5b9);
    z = (z ^ (z >> 27)).wrapping_mul(0x94d049bb133111eb);
    (z ^ (z >> 31)) as i64
}

#[no_mangle]
pub extern "system" fn Java_com_umv_app_NativeEngine_shuffleKey(
    _env: *mut c_void,
    _object: *mut c_void,
    id: i64,
    seed: i64,
) -> i64 {
    shuffle_key(id, seed)
}

#[cfg(test)]
mod tests {
    use super::*;
    use std::collections::HashSet;

    #[test]
    fn deterministic_and_unique() {
        assert_eq!(shuffle_key(42, -123), shuffle_key(42, -123));
        assert_ne!(shuffle_key(42, -123), shuffle_key(42, 123));
        let keys: HashSet<_> = (0..1000).map(|n| shuffle_key(n, 19)).collect();
        assert_eq!(keys.len(), 1000);
    }
}
