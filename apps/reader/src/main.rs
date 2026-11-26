// Читалка: показывает текст страницами на круглом экране.
// Крутишь корону или тапаешь: нижняя половина экрана — дальше, верхняя — назад.
// Текст приходит с компьютера (send_text.py) сообщениями "r1" + B/D/E и сохраняется в памяти часов.
#![cfg_attr(any(target_os = "none", wp2_sim), no_main, cfg_attr(target_os = "none", no_std))]

#[cfg_attr(not(target_os = "none"), allow(dead_code))]
mod logic;

#[cfg(not(any(target_os = "none", wp2_sim)))]
fn main() {}

#[cfg(any(target_os = "none", wp2_sim))]
mod device {
    use crate::logic::{
        apply, next_line, page_label, paginate, row_chars, row_x, row_y, text_of, Applied,
        BLOB_MAX, MAGIC, MAX_PAGES, ROWS,
    };
    use cmf_wp2_app::{Api, BUTTON, CROWN, MSG_MAX, PAUSE, RESUME, TOUCH_DOWN};

    cmf_wp2_app::entry!(main);
    cmf_wp2_app::app_icon!(); // нужен icon.svg рядом с Cargo.toml

    // Буферы по 4 КиБ не помещаются в стек на 8 КиБ: держим их в статиках.
    static mut BLOB: [u8; BLOB_MAX] = [0; BLOB_MAX]; // "R1" + принятый и сохранённый текст
    static mut RX: [u8; BLOB_MAX] = [0; BLOB_MAX]; // текст, который сейчас принимается
    static mut STARTS: [usize; MAX_PAGES] = [0; MAX_PAGES];

    const HINT: &str = "Текста пока нет. Отправь его на часы командой send_text.py";

    fn shown(blob: &[u8; BLOB_MAX], len: usize) -> &str {
        if len == 0 {
            HINT
        } else {
            text_of(&blob[2..2 + len])
        }
    }

    // Длина сохранённого текста (0, если ничего нет или блоб не наш).
    fn load_saved(api: &Api, blob: &mut [u8; BLOB_MAX]) -> usize {
        let n = api.load(&mut blob[..]);
        if n > 2 && blob[..2] == MAGIC {
            n as usize - 2
        } else {
            blob[..2].copy_from_slice(&MAGIC);
            0
        }
    }

    fn draw(api: &Api, text: &str, starts: &[usize; MAX_PAGES], page: usize, pages: usize) {
        api.rect(0, 0, api.width, api.height, 0x0000);
        let mut pos = starts[page];
        for r in 0..ROWS {
            if pos >= text.len() {
                break;
            }
            let (s, e, next) = next_line(text, pos, row_chars(r));
            if e > s {
                api.text(row_x(r) as i16, row_y(r) as i16, &text[s..e], 0xFFFF);
            }
            pos = next;
        }
        let mut b = [0u8; 8];
        let label = page_label(page, pages, &mut b);
        api.text(233 - 8 * label.len() as i16, 410, label, 0x8410);
        api.show();
    }

    fn main(api: &'static Api) -> i32 {
        let (blob, rx, starts) = unsafe {
            (
                &mut *core::ptr::addr_of_mut!(BLOB),
                &mut *core::ptr::addr_of_mut!(RX),
                &mut *core::ptr::addr_of_mut!(STARTS),
            )
        };
        let mut len = load_saved(api, blob);
        let mut rx_len = 0usize;
        let mut pages = paginate(shown(blob, len), starts);
        let mut page = 0usize;
        let mut dirty = true;

        loop {
            if dirty {
                draw(api, shown(blob, len), starts, page, pages);
                dirty = false;
            }

            if let Some(e) = api.event(500) {
                match e.kind {
                    BUTTON => return 0,
                    PAUSE => loop {
                        match api.event(u32::MAX).map(|e| e.kind) {
                            Some(RESUME) => break,
                            Some(BUTTON) => return 0,
                            _ => {}
                        }
                    },
                    CROWN => {
                        let np = (page as i32 + e.delta as i32).clamp(0, pages as i32 - 1) as usize;
                        if np != page {
                            page = np;
                        }
                    }
                    TOUCH_DOWN => {
                        let np = if e.y >= 233 {
                            (page + 1).min(pages - 1)
                        } else {
                            page.saturating_sub(1)
                        };
                        if np != page {
                            page = np;
                        }
                    }
                    _ => {}
                }
                dirty = true; // после паузы и любого ввода перерисовываем
            }

            // Приём текста: B (начало), D (куски), E (конец).
            let mut m = [0u8; MSG_MAX];
            while let Some(msg) = api.recv(&mut m) {
                if apply(msg, rx, &mut rx_len) == Applied::Done {
                    blob[2..2 + rx_len].copy_from_slice(&rx[..rx_len]);
                    len = rx_len;
                    let _ = api.save(&blob[..2 + len]);
                    pages = paginate(shown(blob, len), starts);
                    page = 0;
                    dirty = true;
                }
            }
        }
    }
}
