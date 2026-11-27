// PhotoHD: показывает одно цветное фото 233x233 (256 цветов), зашитое в само приложение.
// Фото записывает телефон при создании файла приложения (Android-приложение, вкладка «Галерея»).
// Кнопка закрывает приложение.
#![cfg_attr(any(target_os = "none", wp2_sim), no_main, cfg_attr(target_os = "none", no_std))]

#[cfg_attr(not(target_os = "none"), allow(dead_code))]
mod logic;

#[cfg(not(any(target_os = "none", wp2_sim)))]
fn main() {}

#[cfg(any(target_os = "none", wp2_sim))]
mod device {
    use crate::logic::{index, palette, valid, SCALE, TOTAL, TPL_MAGIC, W};
    use cmf_wp2_app::{Api, BUTTON, PAUSE, RESUME};

    cmf_wp2_app::entry!(main);
    cmf_wp2_app::app_icon!(); // нужен icon.svg рядом с Cargo.toml

    // Заготовка под фото: TPL_MAGIC, дальше 0xA5. Ненулевая, чтобы лежать в образе приложения, а не в bss.
    const fn template() -> [u8; TOTAL] {
        let mut a = [0xA5u8; TOTAL];
        let mut i = 0;
        while i < 8 {
            a[i] = TPL_MAGIC[i];
            i += 1;
        }
        a
    }

    static PHOTO: [u8; TOTAL] = template();

    // volatile: иначе компилятор «знает» содержимое заготовки и подставит константы вместо фото.
    fn get(i: usize) -> u8 {
        unsafe { core::ptr::read_volatile(PHOTO.as_ptr().add(i)) }
    }

    fn draw_hint(api: &Api) {
        api.rect(0, 0, api.width, api.height, 0x0000);
        for (i, line) in ["Фото не записано.", "Создай файл в приложении", "на телефоне"].iter().enumerate() {
            let w = line.chars().count() as i16;
            api.text(233 - 8 * w, 190 + 26 * i as i16, line, 0xFFFF);
        }
        api.show();
    }

    // Подряд идущие пиксели одного цвета склеиваются в один rect; чёрный фон не рисуем.
    fn draw_photo(api: &Api) {
        api.rect(0, 0, api.width, api.height, 0x0000);
        for y in 0..W {
            let mut x = 0;
            while x < W {
                let idx = index(&get, x, y);
                let mut end = x + 1;
                while end < W && index(&get, end, y) == idx {
                    end += 1;
                }
                let color = palette(&get, idx);
                if color != 0 {
                    api.rect(
                        (x as i32 * SCALE) as i16,
                        (y as i32 * SCALE) as i16,
                        ((end - x) as u16) * SCALE as u16,
                        SCALE as u16,
                        color,
                    );
                }
                x = end;
            }
        }
        api.show();
    }

    fn main(api: &'static Api) -> i32 {
        let ok = valid(&get);
        loop {
            if ok {
                draw_photo(api);
            } else {
                draw_hint(api);
            }
            loop {
                match api.event(u32::MAX).map(|e| e.kind) {
                    Some(BUTTON) => return 0,
                    Some(PAUSE) => {
                        loop {
                            match api.event(u32::MAX).map(|e| e.kind) {
                                Some(RESUME) => break,
                                Some(BUTTON) => return 0,
                                _ => {}
                            }
                        }
                        break; // после паузы перерисовываем
                    }
                    _ => {}
                }
            }
        }
    }
}
