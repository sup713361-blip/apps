// Чистая логика приложения PhotoHD: без Api, поэтому `cargo test` гоняет её на компьютере.
//
// Фото 233x233, 256 цветов (палитра RGB565 + по байту на пиксель) зашито ПРЯМО В ПРИЛОЖЕНИЕ:
// телефон берёт готовый photohd.wp2app, находит в нём заготовку TPL_MAGIC, записывает туда фото
// и пересчитывает контрольные суммы. Поэтому лимит хранилища в 4 КиБ не мешает.
// Размер образа приложения не больше 128 КиБ: иконка ~27 КиБ + фото ~54 КиБ + код.

/// Заготовка в шаблоне: телефон ищет эти 8 байт, чтобы найти место для фото.
/// Сам код нигде их не сравнивает, чтобы они встречались в файле ровно один раз.
pub const TPL_MAGIC: [u8; 8] = *b"PHDTMPL0";
/// Начало настоящего фото, которое пишет телефон.
pub const MAGIC: [u8; 8] = *b"PHOTOHD1";
pub const W: usize = 233;
pub const SCALE: i32 = 2; // 233 * 2 = 466: ровно весь экран

pub const PAL_OFF: usize = 12; // "PHOTOHD1" + ширина u16 + высота u16
pub const PAL_BYTES: usize = 256 * 2;
pub const PIX_OFF: usize = PAL_OFF + PAL_BYTES;
pub const TOTAL: usize = PIX_OFF + W * W; // 54813

fn u16le(get: &impl Fn(usize) -> u8, at: usize) -> u16 {
    get(at) as u16 | (get(at + 1) as u16) << 8
}

/// В области лежит фото (а не пустая заготовка)?
pub fn valid(get: &impl Fn(usize) -> u8) -> bool {
    (0..8).all(|i| get(i) == MAGIC[i]) && u16le(get, 8) as usize == W && u16le(get, 10) as usize == W
}

/// Цвет палитры RGB565.
pub fn palette(get: &impl Fn(usize) -> u8, i: u8) -> u16 {
    u16le(get, PAL_OFF + 2 * i as usize)
}

/// Номер цвета пикселя (x, y).
pub fn index(get: &impl Fn(usize) -> u8, x: usize, y: usize) -> u8 {
    get(PIX_OFF + y * W + x)
}

#[cfg(test)]
mod tests {
    use super::*;

    fn photo() -> Vec<u8> {
        let mut v = vec![0u8; TOTAL];
        v[..8].copy_from_slice(&MAGIC);
        v[8..10].copy_from_slice(&(W as u16).to_le_bytes());
        v[10..12].copy_from_slice(&(W as u16).to_le_bytes());
        v[PAL_OFF + 2..PAL_OFF + 4].copy_from_slice(&0xF800u16.to_le_bytes()); // цвет 1 красный
        v[PIX_OFF + W * 2 + 5] = 1; // пиксель (5, 2)
        v
    }

    #[test]
    fn layout_fits_the_image_budget() {
        assert_eq!(TOTAL, 54813);
        // иконка 96x96x3 + заголовок ~ 27.7 КиБ, код с запасом 16 КиБ, всё в 128 КиБ
        assert!(TOTAL + 28_000 + 16_384 < 128 * 1024);
        assert_eq!(W as i32 * SCALE, 466);
    }

    #[test]
    fn valid_photo_and_lookups() {
        let v = photo();
        let get = |i: usize| v[i];
        assert!(valid(&get));
        assert_eq!(palette(&get, 1), 0xF800);
        assert_eq!(palette(&get, 0), 0);
        assert_eq!(index(&get, 5, 2), 1);
        assert_eq!(index(&get, 4, 2), 0);
    }

    #[test]
    fn template_and_garbage_are_not_valid() {
        let mut v = vec![0xA5u8; TOTAL];
        v[..8].copy_from_slice(&TPL_MAGIC);
        assert!(!valid(&|i: usize| v[i]));
        let mut p = photo();
        p[8] = 0; // неверная ширина
        assert!(!valid(&|i: usize| p[i]));
    }
}
