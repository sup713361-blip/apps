// Chat: вопрос нейросети по школьному предмету. Выбираешь предмет, печатаешь вопрос (клавиатура сверху,
// тач-пад снизу, заготовки слов), телефон спрашивает ИИ и присылает ответ, который листается короной.
//
// Управление: тач-пад: тап в нижней зоне вводит клавишу из того же места клавиатуры сверху (событий
// движения пальца у часов нет). Корона: вправо пробел, влево стереть символ. Кнопка: назад.
#![cfg_attr(any(target_os = "none", wp2_sim), no_main, cfg_attr(target_os = "none", no_std))]

#[cfg_attr(not(target_os = "none"), allow(dead_code))]
mod logic;

#[cfg(not(any(target_os = "none", wp2_sim)))]
fn main() {}

#[cfg(any(target_os = "none", wp2_sim))]
mod device {
    use crate::logic::{
        apply_answer, key_direct, key_pad, key_rect, menu_hit, next_line, page_label, paginate, question_message,
        row_chars, row_x, row_y, rows, text_of, Act, Applied, Input, Layer, ANS_MAX, A_ROWS, MAX_PAGES, MENU_H,
        MENU_W, MENU_X0, MENU_Y0, PAD_H, PAD_W, PAD_X0, PAD_Y0, SUBJECTS,
    };
    use cmf_wp2_app::{Api, BUTTON, CROWN, MSG_MAX, PAUSE, RESUME, TOUCH_DOWN};

    cmf_wp2_app::entry!(main);
    cmf_wp2_app::app_icon!(); // нужен icon.svg рядом с Cargo.toml

    static mut ANS: [u8; ANS_MAX] = [0; ANS_MAX];
    static mut STARTS: [usize; MAX_PAGES] = [0; MAX_PAGES];
    static mut INPUT: Input = Input::new();

    const BLACK: u16 = 0x0000;
    const WHITE: u16 = 0xFFFF;
    const DIM: u16 = 0x8410;
    const KEY: u16 = 0x2124;
    const FKEY: u16 = 0x39E7;
    const HI: u16 = 0xFD20;
    const PAD: u16 = 0x1082;
    const RED: u16 = 0xF800;

    const WAIT: &str = "Думаю...";
    const WAIT_LONG: &str = "Думаю... Нет ответа? Открой приложение на телефоне, вкладка ИИ, и нажми Запустить чат.";

    #[derive(Clone, Copy, PartialEq)]
    enum Screen {
        Menu,
        Input,
        Answer,
    }

    fn centered(api: &Api, y: i16, s: &str, color: u16) {
        api.text(233 - 8 * s.chars().count() as i16, y, s, color);
    }

    // ------------------------------------------------------------ меню

    fn draw_menu(api: &Api) {
        api.rect(0, 0, api.width, api.height, BLACK);
        centered(api, 16, "Предмет", DIM);
        for (i, s) in SUBJECTS.iter().enumerate() {
            let y = MENU_Y0 + MENU_H * i as i32;
            api.rect(MENU_X0 as i16, y as i16, MENU_W as u16, (MENU_H - 4) as u16, KEY);
            centered(api, (y + 10) as i16, s, WHITE);
        }
        api.show();
    }

    // ------------------------------------------------------------ ввод

    fn draw_key(api: &Api, layer: Layer, r: usize, c: usize, hi: bool) {
        let key = rows(layer)[r][c];
        let (x, y, w, h) = key_rect(layer, r, c);
        let color = if hi {
            HI
        } else if matches!(key.act, Act::Ins(_)) {
            KEY
        } else {
            FKEY
        };
        api.rect((x + 1) as i16, (y + 1) as i16, (w - 2) as u16, (h - 2) as u16, color);
        let n = key.label.chars().count() as i32;
        api.text((x + w / 2 - 8 * n) as i16, (y + (h - 16) / 2) as i16, key.label, WHITE);
    }

    fn draw_input_line(api: &Api, input: &Input) {
        api.rect(100, 40, 266, 24, BLACK);
        // последние 15 символов и курсор
        let mut b = [0u8; 64];
        let tail = input.tail(15).as_bytes();
        b[..tail.len()].copy_from_slice(tail);
        b[tail.len()] = b'|';
        if let Ok(s) = core::str::from_utf8(&b[..tail.len() + 1]) {
            api.text(105, 44, s, WHITE);
        }
    }

    fn draw_status(api: &Api, s: &str) {
        api.rect(80, 228, 306, 22, BLACK);
        if !s.is_empty() {
            centered(api, 232, s, RED);
        }
    }

    fn draw_input(api: &Api, layer: Layer, subject: usize, input: &Input, status: &str) {
        api.rect(0, 0, api.width, api.height, BLACK);
        centered(api, 16, SUBJECTS[subject], DIM);
        draw_input_line(api, input);
        for (r, row) in rows(layer).iter().enumerate() {
            for c in 0..row.len() {
                draw_key(api, layer, r, c, false);
            }
        }
        draw_status(api, status);
        api.rect(PAD_X0 as i16, PAD_Y0 as i16, PAD_W as u16, PAD_H as u16, PAD);
        centered(api, 316, "тач-пад", FKEY);
        api.show();
    }

    // ------------------------------------------------------------ ответ

    fn shown<'a>(ans: &'a [u8; ANS_MAX], len: usize, waited_long: bool) -> &'a str {
        if len == 0 {
            if waited_long {
                WAIT_LONG
            } else {
                WAIT
            }
        } else {
            text_of(&ans[..len])
        }
    }

    fn draw_answer(api: &Api, text: &str, starts: &[usize; MAX_PAGES], page: usize, pages: usize) {
        api.rect(0, 0, api.width, api.height, BLACK);
        let mut pos = starts[page];
        for r in 0..A_ROWS {
            if pos >= text.len() {
                break;
            }
            let (s, e, next) = next_line(text, pos, row_chars(r));
            if e > s {
                api.text(row_x(r) as i16, row_y(r) as i16, &text[s..e], WHITE);
            }
            pos = next;
        }
        let mut b = [0u8; 8];
        let label = page_label(page, pages, &mut b);
        api.text(233 - 8 * label.len() as i16, 410, label, DIM);
        api.show();
    }

    fn main(api: &'static Api) -> i32 {
        let (ans, starts, input) = unsafe {
            (
                &mut *core::ptr::addr_of_mut!(ANS),
                &mut *core::ptr::addr_of_mut!(STARTS),
                &mut *core::ptr::addr_of_mut!(INPUT),
            )
        };
        let mut screen = Screen::Menu;
        let mut subject = 0usize;
        let mut layer = Layer::Letters;
        let mut pressed: Option<(usize, usize)> = None; // подсвеченная клавиша
        let mut status: &str = "";
        let mut ans_len = 0usize;
        let mut waiting = false;
        let mut waited = 0u32; // сколько раз по 0,5 с ждём ответ
        let mut pages = 1usize;
        let mut page = 0usize;
        let mut dirty = true;

        loop {
            if dirty {
                match screen {
                    Screen::Menu => draw_menu(api),
                    Screen::Input => draw_input(api, layer, subject, input, status),
                    Screen::Answer => draw_answer(api, shown(ans, ans_len, waited >= 40), starts, page, pages),
                }
                pressed = None;
                dirty = false;
            }

            if let Some(e) = api.event(500) {
                match e.kind {
                    BUTTON => match screen {
                        Screen::Menu => return 0,
                        Screen::Input => {
                            screen = Screen::Menu;
                            dirty = true;
                        }
                        Screen::Answer => {
                            input.clear(); // новый вопрос в том же предмете
                            status = "";
                            screen = Screen::Input;
                            dirty = true;
                        }
                    },
                    PAUSE => {
                        loop {
                            match api.event(u32::MAX).map(|e| e.kind) {
                                Some(RESUME) => break,
                                Some(BUTTON) => return 0,
                                _ => {}
                            }
                        }
                        dirty = true;
                    }
                    CROWN => match screen {
                        Screen::Input => {
                            if e.delta > 0 {
                                input.space();
                            } else if e.delta < 0 {
                                input.back();
                            }
                            draw_input_line(api, input);
                            api.show();
                        }
                        Screen::Answer => {
                            let np = (page as i32 + e.delta as i32).clamp(0, pages as i32 - 1) as usize;
                            if np != page {
                                page = np;
                                dirty = true;
                            }
                        }
                        Screen::Menu => {}
                    },
                    TOUCH_DOWN => {
                        let (x, y) = (e.x as i32, e.y as i32);
                        match screen {
                            Screen::Menu => {
                                if let Some(i) = menu_hit(y) {
                                    subject = i;
                                    input.clear();
                                    status = "";
                                    layer = Layer::Letters;
                                    screen = Screen::Input;
                                    dirty = true;
                                }
                            }
                            Screen::Answer => {
                                if y >= 233 {
                                    if page + 1 < pages {
                                        page += 1;
                                        dirty = true;
                                    } else if !waiting {
                                        // дальше листать нечего: задать следующий вопрос
                                        input.clear();
                                        status = "";
                                        screen = Screen::Input;
                                        dirty = true;
                                    }
                                } else if page > 0 {
                                    page -= 1;
                                    dirty = true;
                                }
                            }
                            Screen::Input => {
                                let hit = key_direct(layer, x, y).or_else(|| key_pad(layer, x, y));
                                if let Some((r, c)) = hit {
                                    if let Some((pr, pc)) = pressed {
                                        draw_key(api, layer, pr, pc, false);
                                    }
                                    let key = rows(layer)[r][c];
                                    status = "";
                                    match key.act {
                                        Act::Ins(s) => {
                                            if !input.push(s) {
                                                status = "Слишком длинно";
                                            }
                                        }
                                        Act::Back => input.back(),
                                        Act::Space => input.space(),
                                        Act::Go(l) => {
                                            layer = l;
                                            dirty = true;
                                        }
                                        Act::Send => {
                                            if input.len() == 0 {
                                                status = "Напиши вопрос";
                                            } else {
                                                let mut out = [0u8; 128];
                                                let msg = question_message(subject as u8, input.text(), &mut out);
                                                if api.send(msg) == 0 {
                                                    ans_len = 0;
                                                    waiting = true;
                                                    waited = 0;
                                                    pages = paginate(WAIT, starts);
                                                    page = 0;
                                                    screen = Screen::Answer;
                                                    dirty = true;
                                                } else {
                                                    status = "Нет связи с телефоном";
                                                }
                                            }
                                        }
                                    }
                                    if !dirty {
                                        draw_key(api, layer, r, c, true);
                                        pressed = Some((r, c));
                                        draw_input_line(api, input);
                                        draw_status(api, status);
                                        api.show();
                                    }
                                }
                            }
                        }
                    }
                    _ => {}
                }
            } else if screen == Screen::Answer && waiting {
                waited += 1;
                if waited == 40 {
                    dirty = true; // 20 секунд без ответа: показываем подсказку
                }
            }

            // Ответ от телефона: r2B, r2D..., r2E
            let mut m = [0u8; MSG_MAX];
            while let Some(msg) = api.recv(&mut m) {
                if apply_answer(msg, ans, &mut ans_len) == Applied::Done {
                    waiting = false;
                    pages = paginate(shown(ans, ans_len, false), starts);
                    page = 0;
                    screen = Screen::Answer;
                    dirty = true;
                }
            }
        }
    }
}
