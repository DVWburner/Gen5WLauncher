/*
 * Marks two services of an Android Auto ServiceDiscoveryResponse as a second display.
 * SPDX-License-Identifier: Apache-2.0
 *
 * The car's Android Auto library is older than second displays, so it cannot write their fields:
 *   MediaSinkService.display_id = 6, .display_type = 7 (1 = cluster)
 *   InputSourceService.display_id = 5
 *   VideoConfiguration.ui_config = 11, on request: how the phone should lay out and light the map
 * This works on the finished message. Everything it does not add is copied byte for byte.
 */
#include <stdint.h>
#include <string.h>

enum { MODE_ADD = 1, MODE_DROP_VIDEO = 2, MODE_DROP_INPUT = 4 };
enum { VIDEO_SERVICE = 22, INPUT_SERVICE = 23 };
enum { REWRITE_ROOM = 128, UI_ROOM = 64 };

static int read_varint(const uint8_t **p, const uint8_t *end, uint32_t *value) {
    uint64_t v = 0;
    for (int shift = 0; shift < 64; shift += 7) {
        if (*p >= end) return 0;
        uint8_t b = *(*p)++;
        v |= (uint64_t)(b & 127) << shift;
        if (!(b & 128)) { *value = (uint32_t)v; return v <= 0xffffffffu; }
    }
    return 0;
}

static uint8_t *write_varint(uint8_t *out, uint32_t v) {
    while (v > 127) { *out++ = (uint8_t)(v | 128); v >>= 7; }
    *out++ = (uint8_t)v;
    return out;
}

/* Moves past one field. For a length-delimited field, body and size describe its contents. */
static int next_field(const uint8_t **p, const uint8_t *end, uint32_t *tag, const uint8_t **body, uint32_t *size) {
    if (!read_varint(p, end, tag)) return 0;
    *body = *p;
    *size = 0;
    uint32_t n;
    switch (*tag & 7) {
        case 0: return read_varint(p, end, size);
        case 1: n = 8; break;
        case 5: n = 4; break;
        case 2:
            if (!read_varint(p, end, &n)) return 0;
            *body = *p;
            *size = n;
            break;
        default: return 0;
    }
    if (n > (uint32_t)(end - *p)) return 0;
    *p += n;
    return 1;
}

/* One UiConfig, with its field header. Insets are top, bottom, left, right. */
static uint32_t ui_field(uint8_t *out, int theme, int own_turns, const uint32_t margins[4], const uint32_t insets[4]) {
    uint8_t ui[UI_ROOM], *o = ui;
    for (int field = 1; field <= 3; field++) { /* margins, content_insets, stable_content_insets */
        const uint32_t *from = field == 1 ? margins : insets;
        uint8_t box[24], *b = box;
        for (int i = 0; i < 4; i++) {
            *b++ = (uint8_t)((i + 1) << 3);
            b = write_varint(b, from[i] & 0x3fff);
        }
        *o++ = (uint8_t)(field << 3 | 2);
        *o++ = (uint8_t)(b - box);
        for (uint8_t *c = box; c < b; c++) *o++ = *c;
    }
    *o++ = 4 << 3;
    *o++ = (uint8_t)(theme & 3);
    if (own_turns) { *o++ = 5 << 3; *o++ = 5; } /* the car shows the next turn itself */
    uint8_t *t = out;
    *t++ = 11 << 3 | 2;
    *t++ = (uint8_t)(o - ui);
    for (uint8_t *c = ui; c < o; c++) *t++ = *c;
    return (uint32_t)(t - out);
}

/* Copies a MediaSinkService and adds ui to its video configurations. With out = 0 it only measures. */
static uint32_t copy_sink(const uint8_t *in, uint32_t n, const uint8_t *ui, uint32_t ui_size, uint8_t *out) {
    const uint8_t *p = in, *end = in + n;
    uint32_t total = 0;
    while (p < end) {
        const uint8_t *start = p, *body;
        uint32_t tag, size;
        if (!next_field(&p, end, &tag, &body, &size)) return 0;
        uint8_t head[8];
        uint32_t head_size = 0, more = 0;
        if (tag == (4 << 3 | 2)) {
            head_size = (uint32_t)(write_varint(write_varint(head, tag), size + ui_size) - head);
            more = ui_size;
        } else {
            body = start;
            size = (uint32_t)(p - start);
        }
        if (out) {
            memcpy(out + total, head, head_size);
            memcpy(out + total + head_size, body, size);
            if (more) memcpy(out + total + head_size + size, ui, more);
        }
        total += head_size + size + more;
    }
    return total;
}

/* Returns the new length, or 0 if the message is not understood. out needs n + REWRITE_ROOM bytes. */
static uint32_t rewrite(const uint8_t *in, uint32_t n, uint8_t *out, int mode, const uint8_t *ui, uint32_t ui_size) {
    static const uint8_t video_extra[] = {0x30, 1, 0x38, 1}, input_extra[] = {0x28, 1};
    const uint8_t *p = in, *end = in + n;
    uint8_t *o = out;
    int added = 0;
    while (p < end) {
        const uint8_t *start = p, *body;
        uint32_t tag, size;
        if (!next_field(&p, end, &tag, &body, &size)) return 0;
        const uint8_t *part = 0, *part_start = 0, *part_end = 0;
        uint32_t id = 0, part_tag = 0, part_size = 0;
        if (tag == (1 << 3 | 2)) {
            const uint8_t *q = body, *qend = body + size;
            while (q < qend) {
                const uint8_t *at = q, *b;
                uint32_t t, s;
                if (!next_field(&q, qend, &t, &b, &s)) return 0;
                if (t == (1 << 3 | 0)) id = s;
                if (t == (3 << 3 | 2) || t == (4 << 3 | 2)) {
                    part = b; part_start = at; part_end = q; part_tag = t; part_size = s;
                }
            }
        }
        int video = id == VIDEO_SERVICE && part_tag == (3 << 3 | 2);
        int input = id == INPUT_SERVICE && part_tag == (4 << 3 | 2);
        if ((video && (mode & MODE_DROP_VIDEO)) || (input && (mode & MODE_DROP_INPUT))) continue;
        if ((!video && !input) || !(mode & MODE_ADD)) {
            memcpy(o, start, (size_t)(p - start));
            o += p - start;
            continue;
        }
        const uint8_t *extra = video ? video_extra : input_extra;
        uint32_t extra_size = video ? sizeof video_extra : sizeof input_extra;
        uint32_t old_size = part_size;
        int with_ui = video && ui_size;
        if (with_ui) {
            part_size = copy_sink(part, old_size, ui, ui_size, 0);
            /* One video configuration is expected; more would not fit the room set aside. */
            if (part_size < old_size + ui_size || part_size > old_size + ui_size + 4) return 0;
        }
        uint8_t head[8];
        uint32_t head_size = (uint32_t)(write_varint(write_varint(head, part_tag), part_size + extra_size) - head);
        uint32_t before = (uint32_t)(part_start - body), after = (uint32_t)(body + size - part_end);
        o = write_varint(o, tag);
        o = write_varint(o, before + head_size + part_size + extra_size + after);
        memcpy(o, body, before); o += before;
        memcpy(o, head, head_size); o += head_size;
        if (with_ui) copy_sink(part, old_size, ui, ui_size, o);
        else memcpy(o, part, part_size);
        o += part_size;
        memcpy(o, extra, extra_size); o += extra_size;
        memcpy(o, part_end, after); o += after;
        added++;
    }
    if ((mode & MODE_ADD) && added != 2) return 0;
    return (uint32_t)(o - out);
}
