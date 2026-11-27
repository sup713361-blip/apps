// Чистая логика приложения Photo: без Api, поэтому `cargo test` гоняет её на компьютере.
// Фото 126x126, 4 оттенка серого (2 бита на пиксель, 4 пикселя в байте, старшие биты первыми).
// Всё помещается в один блоб хранилища (4096 байт): "P1" + 3969 байт пикселей.

pub const MAGIC: [u8; 2] = *b"P1";
pub const BLOB_MAX: usize = 4096; // STORE_MAX из app-guide
pub const PW: usize = 126;
pub const PIX_BYTES: usize = PW * PW / 4; // 3969
pub const FILE_BYTES: usize = 2 + PIX_BYTES;
pub const CHUNK: usize = 120; // байт картинки в одном сообщении (128 - "r1I" - номер куска)
pub const SCALE: i32 = 3; // каждый пиксель рисуется квадратом 3x3
pub const ORIGIN: i32 = (466 - PW as i32 * SCALE) / 2;

/// Оттенок 0..=3 в RGB565.
pub fn gray565(level: u8) -> u16 {
    let v = (level.min(3) as u16) * 85;
    ((v >> 3) << 11) | ((v >> 2) << 5) | (v >> 3)
}

pub fn level(blob: &[u8; BLOB_MAX], x: usize, y: usize) -> u8 {
    let i = y * PW + x;
    (blob[2 + i / 4] >> (6 - 2 * (i % 4))) & 3
}

/// Блоб, прочитанный из хранилища, — наше фото?
pub fn saved_ok(loaded: i32, blob: &[u8; BLOB_MAX]) -> bool {
    loaded == FILE_BYTES as i32 && blob[..2] == MAGIC
}

#[derive(Debug, PartialEq)]
pub enum Applied {
    Ignored,
    Partial,
    Done,
}

/// Сообщения: "r1G" начало, "r1I" + номер куска (u16, big endian) + данные, "r1J" конец.
pub fn apply(msg: &[u8], blob: &mut [u8; BLOB_MAX]) -> Applied {
    match msg {
        [b'r', b'1', b'G', ..] => {
            blob[2..FILE_BYTES].fill(0);
            Applied::Partial
        }
        [b'r', b'1', b'I', hi, lo, data @ ..] => {
            let off = 2 + (((*hi as usize) << 8) | *lo as usize) * CHUNK;
            if off < FILE_BYTES {
                let n = data.len().min(FILE_BYTES - off);
                blob[off..off + n].copy_from_slice(&data[..n]);
            }
            Applied::Partial
        }
        [b'r', b'1', b'J', ..] => Applied::Done,
        _ => Applied::Ignored,
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn sizes_fit_the_store() {
        assert_eq!(PIX_BYTES, 3969);
        assert!(FILE_BYTES <= BLOB_MAX);
        assert!(ORIGIN >= 0 && ORIGIN + PW as i32 * SCALE <= 466);
    }

    #[test]
    fn gray_levels() {
        assert_eq!(gray565(0), 0x0000);
        assert_eq!(gray565(3), 0xFFFF);
        assert!(gray565(2) > gray565(1));
        assert_eq!(gray565(9), 0xFFFF);
    }

    #[test]
    fn pixel_packing_four_per_byte() {
        let mut blob = [0u8; BLOB_MAX];
        blob[2] = 0b11_10_01_00;
        assert_eq!(level(&blob, 0, 0), 3);
        assert_eq!(level(&blob, 1, 0), 2);
        assert_eq!(level(&blob, 2, 0), 1);
        assert_eq!(level(&blob, 3, 0), 0);
        // последний пиксель: индекс 126*126-1 = 15875, байт 2 + 3968, младшие 2 бита
        blob[FILE_BYTES - 1] = 0b00_00_00_10;
        assert_eq!(level(&blob, PW - 1, PW - 1), 2);
    }

    #[test]
    fn transfer_flow() {
        let mut blob = [7u8; BLOB_MAX];
        blob[..2].copy_from_slice(&MAGIC);
        assert_eq!(apply(b"r1G", &mut blob), Applied::Partial);
        assert!(blob[2..FILE_BYTES].iter().all(|&b| b == 0));
        assert_eq!(&blob[..2], &MAGIC);
        let mut m = vec![b'r', b'1', b'I', 0, 1];
        m.extend_from_slice(&[0xAB; CHUNK]);
        assert_eq!(apply(&m, &mut blob), Applied::Partial);
        assert_eq!(blob[2 + CHUNK], 0xAB);
        assert_eq!(blob[2 + CHUNK - 1], 0);
        // последний неполный кусок обрезается, чужой индекс не паникует
        let last = PIX_BYTES / CHUNK;
        let mut t = vec![b'r', b'1', b'I', (last >> 8) as u8, last as u8];
        t.extend_from_slice(&[0xCD; CHUNK]);
        assert_eq!(apply(&t, &mut blob), Applied::Partial);
        assert_eq!(blob[FILE_BYTES - 1], 0xCD);
        assert_eq!(blob[FILE_BYTES], 7); // за границей файла ничего не тронуто
        let mut far = vec![b'r', b'1', b'I', 0xFF, 0xFF];
        far.extend_from_slice(&[1; CHUNK]);
        assert_eq!(apply(&far, &mut blob), Applied::Partial);
        assert_eq!(apply(b"r1J", &mut blob), Applied::Done);
        assert_eq!(apply(b"r1D", &mut blob), Applied::Ignored);
    }

    #[test]
    fn saved_blob_check() {
        let mut blob = [0u8; BLOB_MAX];
        blob[..2].copy_from_slice(&MAGIC);
        assert!(saved_ok(FILE_BYTES as i32, &blob));
        assert!(!saved_ok(0, &blob));
        assert!(!saved_ok(-5, &blob));
        blob[0] = b'X';
        assert!(!saved_ok(FILE_BYTES as i32, &blob));
    }
}
