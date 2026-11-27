// Photo: хранит одно фото 126x126 в 4 оттенках серого и показывает его сразу при открытии.
// Фото приходит с телефона сообщениями "r1G" / "r1I" / "r1J" (см. logic.rs) и остаётся
// в памяти часов, пока не придёт другое. Кнопка закрывает приложение.
#![cfg_attr(any(target_os = "none", wp2_sim), no_main, cfg_attr(target_os = "none", no_std))]

#[cfg_attr(not(target_os = "none"), allow(dead_code))]
mod logic;

#[cfg(not(any(target_os = "none", wp2_sim)))]
fn main() {}

#[cfg(any(target_os = "none", wp2_sim))]
mod device {
    use crate::logic::{
        apply, gray565, level, saved_ok, Applied, BLOB_MAX, FILE_BYTES, MAGIC, ORIGIN, PW, SCALE,
    };
    use cmf_wp2_app::{Api, BUTTON, MSG_MAX, PAUSE, RESUME};

    cmf_wp2_app::entry!(main);
    cmf_wp2_app::app_icon!(); // нужен icon.svg рядом с Cargo.toml

    // 4 КиБ не помещаются в стек на 8 КиБ: держим буфер в статике.
    static mut BLOB: [u8; BLOB_MAX] = [0; BLOB_MAX]; // "P1" + пиксели

    fn draw_hint(api: &Api) {
        api.rect(0, 0, api.width, api.height, 0x0000);
        for (i, line) in ["Фото пока нет.", "Отправь его с телефона"].iter().enumerate() {
            let w = line.chars().count() as i16;
            api.text(233 - 8 * w, 210 + 26 * i as i16, line, 0xFFFF);
        }
        api.show();
    }

    // Подряд идущие пиксели одного оттенка склеиваются в один rect; чёрный фон не рисуем.
    fn draw_photo(api: &Api, blob: &[u8; BLOB_MAX]) {
        api.rect(0, 0, api.width, api.height, 0x0000);
        for y in 0..PW {
            let mut x = 0;
            while x < PW {
                let l = level(blob, x, y);
                let mut end = x + 1;
                while end < PW && level(blob, end, y) == l {
                    end += 1;
                }
                if l != 0 {
                    api.rect(
                        (ORIGIN + x as i32 * SCALE) as i16,
                        (ORIGIN + y as i32 * SCALE) as i16,
                        ((end - x) as u16) * SCALE as u16,
                        SCALE as u16,
                        gray565(l),
                    );
                }
                x = end;
            }
        }
        api.show();
    }

    fn main(api: &'static Api) -> i32 {
        let blob = unsafe { &mut *core::ptr::addr_of_mut!(BLOB) };
        let loaded = api.load(&mut blob[..]);
        let mut has = saved_ok(loaded, blob);
        if !has {
            blob[..2].copy_from_slice(&MAGIC);
            blob[2..FILE_BYTES].fill(0);
        }
        let mut dirty = true;

        loop {
            if dirty {
                if has {
                    draw_photo(api, blob);
                } else {
                    draw_hint(api);
                }
                dirty = false;
            }

            if let Some(e) = api.event(500) {
                match e.kind {
                    BUTTON => return 0,
                    PAUSE => {
                        loop {
                            match api.event(u32::MAX).map(|e| e.kind) {
                                Some(RESUME) => break,
                                Some(BUTTON) => return 0,
                                _ => {}
                            }
                        }
                        dirty = true; // после паузы перерисовываем
                    }
                    _ => {}
                }
            }

            // Приём: r1G (начало), r1I (куски), r1J (конец: сохраняем и показываем).
            let mut m = [0u8; MSG_MAX];
            while let Some(msg) = api.recv(&mut m) {
                if apply(msg, blob) == Applied::Done {
                    let _ = api.save(&blob[..FILE_BYTES]);
                    has = true;
                    dirty = true;
                    let _ = api.send(b"r1K"); // подтверждение для телефона: фото принято и сохранено
                }
            }
        }
    }
}
