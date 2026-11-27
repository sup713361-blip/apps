// Чистая логика читалки: без Api, поэтому `cargo test` гоняет её на компьютере.

/// Заголовок блоба в хранилище часов: "R1" + текст.
pub const MAGIC: [u8; 2] = *b"R1";
pub const BLOB_MAX: usize = 4096; // STORE_MAX из app-guide
pub const TEXT_MAX: usize = BLOB_MAX - 2;
pub const MAX_PAGES: usize = 96;

pub const C: i32 = 233; // центр и радиус круглого экрана 466x466
pub const ROWS: usize = 16;
pub const Y0: i32 = 44;
pub const ROW_H: i32 = 22; // клетка 16 px + 6 px зазор
const MARGIN: i32 = 8;
const MAX_CHARS: usize = 28;
const MAX_BYTES: usize = 60; // text() режет всё, что длиннее 64 байт

pub fn isqrt(n: i32) -> i32 {
    if n <= 0 {
        return 0;
    }
    let mut x = 0;
    while (x + 1) * (x + 1) <= n {
        x += 1;
    }
    x
}

pub fn row_y(i: usize) -> i32 {
    Y0 + ROW_H * i as i32
}

/// Сколько символов (клетки 16 px) влезает в строку i с запасом от края круга.
pub fn row_chars(i: usize) -> usize {
    let top = row_y(i);
    let bot = top + 16;
    let d = (top - C).abs().max((bot - C).abs());
    let half = isqrt(C * C - d * d);
    let w = 2 * (half - MARGIN);
    if w < 16 {
        1
    } else {
        ((w / 16) as usize).min(MAX_CHARS)
    }
}

/// Левый край строки i: текст идёт вдоль дуги круга.
pub fn row_x(i: usize) -> i32 {
    C - 8 * row_chars(i) as i32
}

/// Одна строка не длиннее `max` символов, начиная с `pos`.
/// Возвращает (начало, конец, откуда читать дальше). Перенос по словам.
pub fn next_line(text: &str, pos: usize, max: usize) -> (usize, usize, usize) {
    let max = max.max(1);
    let b = text.as_bytes();
    let mut start = pos;
    while start < b.len() && b[start] == b' ' {
        start += 1;
    }
    let mut chars = 0usize;
    let mut bytes = 0usize;
    let mut last_space: Option<usize> = None;
    for (off, ch) in text[start..].char_indices() {
        let i = start + off;
        if ch == '\n' {
            return (start, i, i + 1);
        }
        if chars == max || bytes + ch.len_utf8() > MAX_BYTES {
            if ch == ' ' {
                return (start, i, i + 1);
            }
            return match last_space {
                Some(s) => (start, s, s + 1),
                None => (start, i, i),
            };
        }
        if ch == ' ' {
            last_space = Some(i);
        }
        chars += 1;
        bytes += ch.len_utf8();
    }
    (start, text.len(), text.len())
}

/// Заполняет `starts` началами страниц, возвращает число страниц (минимум 1).
pub fn paginate(text: &str, starts: &mut [usize; MAX_PAGES]) -> usize {
    let mut pos = 0usize;
    let mut pages = 0usize;
    while pos < text.len() && pages < MAX_PAGES {
        starts[pages] = pos;
        pages += 1;
        for r in 0..ROWS {
            if pos >= text.len() {
                break;
            }
            let (_, _, next) = next_line(text, pos, row_chars(r));
            pos = next;
        }
    }
    if pages == 0 {
        starts[0] = 0;
        pages = 1;
    }
    pages
}

/// Самый длинный корректный UTF-8 префикс (чанки могут резать символ пополам).
pub fn text_of(buf: &[u8]) -> &str {
    match core::str::from_utf8(buf) {
        Ok(s) => s,
        Err(e) => core::str::from_utf8(&buf[..e.valid_up_to()]).unwrap_or(""),
    }
}

/// "3/12" без кучи.
pub fn page_label(page: usize, pages: usize, buf: &mut [u8; 8]) -> &str {
    let mut at = 0usize;
    push_num(buf, &mut at, page + 1);
    buf[at] = b'/';
    at += 1;
    push_num(buf, &mut at, pages);
    core::str::from_utf8(&buf[..at]).unwrap_or("?")
}

fn push_num(buf: &mut [u8; 8], at: &mut usize, n: usize) {
    if n >= 100 {
        buf[*at] = b'0' + (n / 100 % 10) as u8;
        *at += 1;
    }
    if n >= 10 {
        buf[*at] = b'0' + (n / 10 % 10) as u8;
        *at += 1;
    }
    buf[*at] = b'0' + (n % 10) as u8;
    *at += 1;
}

#[derive(Debug, PartialEq)]
pub enum Applied {
    Ignored,
    Partial,
    Done,
}

/// Сообщение от компьютера или телефона: "r1" + вид.
/// 'B' начало (очистить приём), 'D' кусок текста, 'E' конец (можно показывать и сохранять).
pub fn apply(msg: &[u8], rx: &mut [u8; BLOB_MAX], rx_len: &mut usize) -> Applied {
    match msg {
        [b'r', b'1', b'B', ..] => {
            *rx_len = 0;
            Applied::Partial
        }
        [b'r', b'1', b'D', data @ ..] => {
            let n = data.len().min(TEXT_MAX - *rx_len);
            rx[*rx_len..*rx_len + n].copy_from_slice(&data[..n]);
            *rx_len += n;
            Applied::Partial
        }
        [b'r', b'1', b'E', ..] => Applied::Done,
        _ => Applied::Ignored,
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn rows_fit_inside_the_circle() {
        for i in 0..ROWS {
            let n = row_chars(i) as i32;
            let (x0, x1) = (row_x(i), row_x(i) + 16 * n);
            for y in [row_y(i), row_y(i) + 16] {
                let dy = y - C;
                for x in [x0, x1] {
                    let dx = x - C;
                    assert!(dx * dx + dy * dy <= C * C, "row {i} sticks out at ({x},{y})");
                }
            }
            assert!(n >= 1 && n <= 28);
        }
        assert_eq!(row_chars(8), 28);
        assert!(row_chars(0) < row_chars(8));
    }

    #[test]
    fn wraps_words() {
        let t = "hello world again";
        assert_eq!(next_line(t, 0, 11), (0, 11, 12)); // "hello world" влезло ровно
        let (s, e, n) = next_line(t, 0, 8);
        assert_eq!(&t[s..e], "hello");
        assert_eq!(&t[n..n + 5], "world");
    }

    #[test]
    fn hard_break_long_word_and_newline() {
        let t = "abcdefghij";
        assert_eq!(next_line(t, 0, 4), (0, 4, 4));
        let t = "ab\ncd";
        assert_eq!(next_line(t, 0, 10), (0, 2, 3));
        assert_eq!(next_line(t, 3, 10), (3, 5, 5));
    }

    #[test]
    fn cyrillic_stays_on_char_boundaries_and_under_64_bytes() {
        let t = "Привет мир это учебный текст на русском языке для проверки переноса строк по кругу";
        let mut pos = 0;
        let mut lines = 0;
        while pos < t.len() {
            let (s, e, n) = next_line(t, pos, 28);
            assert!(t.is_char_boundary(s) && t.is_char_boundary(e) && n > pos);
            assert!(e - s <= 60 && t[s..e].chars().count() <= 28);
            pos = n;
            lines += 1;
        }
        assert!(lines >= 3);
    }

    #[test]
    fn paginate_covers_all_text_and_progresses() {
        let t = "слово ".repeat(400);
        let mut starts = [0usize; MAX_PAGES];
        let pages = paginate(&t, &mut starts);
        assert!(pages > 1 && pages <= MAX_PAGES);
        assert!(starts[..pages].windows(2).all(|w| w[0] < w[1]));
        let empty = paginate("", &mut starts);
        assert_eq!(empty, 1);
    }

    #[test]
    fn max_text_fits_in_pages() {
        let t = "а".repeat(TEXT_MAX / 2);
        let mut starts = [0usize; MAX_PAGES];
        let pages = paginate(&t, &mut starts);
        assert!(pages < MAX_PAGES, "4 KiB text must not hit the page cap");
    }

    #[test]
    fn label() {
        let mut b = [0u8; 8];
        assert_eq!(page_label(2, 12, &mut b), "3/12");
        assert_eq!(page_label(0, 1, &mut b), "1/1");
    }

    #[test]
    fn utf8_cut_in_the_middle_is_trimmed() {
        let s = "Привет";
        let b = s.as_bytes();
        assert_eq!(text_of(&b[..b.len() - 1]), "Приве");
        assert_eq!(text_of(b), "Привет");
    }

    #[test]
    fn message_flow() {
        let mut rx = [0u8; BLOB_MAX];
        let mut len = 5;
        assert_eq!(apply(b"r1B", &mut rx, &mut len), Applied::Partial);
        assert_eq!(len, 0);
        assert_eq!(apply(b"r1Dhel", &mut rx, &mut len), Applied::Partial);
        assert_eq!(apply(b"r1Dlo", &mut rx, &mut len), Applied::Partial);
        assert_eq!(&rx[..len], b"hello");
        assert_eq!(apply(b"r1E", &mut rx, &mut len), Applied::Done);
        assert_eq!(apply(b"zz", &mut rx, &mut len), Applied::Ignored);
        // переполнение режется, а не паникует
        let big = [b'x'; 125];
        for _ in 0..40 {
            apply(&[b"r1D".as_slice(), &big].concat(), &mut rx, &mut len);
        }
        assert_eq!(len, TEXT_MAX);
    }
}
