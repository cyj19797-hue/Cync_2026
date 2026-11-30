package com.sejong.sjc_app.service;

import org.jsoup.nodes.Element;
import org.jsoup.nodes.Node;
import org.jsoup.nodes.TextNode;
import org.jsoup.select.NodeTraversor;
import org.jsoup.select.NodeVisitor;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Set;

/**
 * 공지 본문 HTML에서 글자를 빠짐없이 뽑는다.
 * 블록 태그 경계는 줄바꿈으로, 표는 한 행을 한 줄로(칸 사이는 " | ") 만든다.
 */
final class SchoolNoticeBodyExtractor {
    private static final Set<String> BLOCKS = Set.of(
            "p", "div", "li", "ul", "ol", "dl", "dt", "dd",
            "h1", "h2", "h3", "h4", "h5", "h6",
            "blockquote", "pre", "section", "article", "header", "footer",
            "figure", "figcaption", "hr",
            "table", "thead", "tbody", "tfoot", "caption", "tr");
    private static final Set<String> CELLS = Set.of("td", "th");

    private SchoolNoticeBodyExtractor() {
    }

    static String extract(Element root) {
        Visitor visitor = new Visitor();
        NodeTraversor.traverse(visitor, root);
        String content = visitor.finish();
        content = content.replaceAll("[ \\t]*\n[ \\t]*", "\n");
        content = content.replaceAll("\n{3,}", "\n\n");
        return content.trim();
    }

    private static final class Visitor implements NodeVisitor {
        private final StringBuilder out = new StringBuilder();
        private final StringBuilder line = new StringBuilder();
        private final Deque<Integer> blockStarts = new ArrayDeque<>();
        private final Deque<Boolean> rowHasCell = new ArrayDeque<>();
        private int cellDepth;

        @Override
        public void head(Node node, int depth) {
            if (node instanceof TextNode text) {
                appendText(text.text());
                return;
            }
            if (!(node instanceof Element element)) {
                return;
            }
            String name = element.normalName();
            if (name.equals("br")) {
                if (cellDepth > 0) {
                    appendSpace();
                } else {
                    out.append(takeLine()).append('\n');
                }
            } else if (name.equals("tr")) {
                flushNonBlank();
                blockStarts.push(out.length());
                rowHasCell.push(false);
            } else if (CELLS.contains(name)) {
                if (!rowHasCell.isEmpty() && rowHasCell.peek()) {
                    appendCellSeparator();
                }
                if (!rowHasCell.isEmpty()) {
                    rowHasCell.pop();
                    rowHasCell.push(true);
                }
                cellDepth++;
            } else if (BLOCKS.contains(name)) {
                if (cellDepth > 0) {
                    appendSpace();
                } else {
                    flushNonBlank();
                    blockStarts.push(out.length());
                }
            }
        }

        @Override
        public void tail(Node node, int depth) {
            if (!(node instanceof Element element)) {
                return;
            }
            String name = element.normalName();
            if (name.equals("tr")) {
                if (!rowHasCell.isEmpty()) {
                    rowHasCell.pop();
                }
                endBlock();
            } else if (CELLS.contains(name)) {
                cellDepth = Math.max(0, cellDepth - 1);
            } else if (BLOCKS.contains(name)) {
                if (cellDepth > 0) {
                    appendSpace();
                } else {
                    endBlock();
                }
            }
        }

        String finish() {
            flushNonBlank();
            return out.toString();
        }

        /** 블록이 끝날 때: 글이 있으면 줄을 닫고, 아무 것도 만들지 않은 빈 블록이면 빈 줄 하나를 남긴다. */
        private void endBlock() {
            int start = blockStarts.isEmpty() ? out.length() : blockStarts.pop();
            if (!line.toString().isBlank()) {
                out.append(takeLine()).append('\n');
            } else if (out.length() == start) {
                line.setLength(0);
                out.append('\n');
            } else {
                line.setLength(0);
            }
        }

        private void flushNonBlank() {
            if (!line.toString().isBlank()) {
                out.append(takeLine()).append('\n');
            } else {
                line.setLength(0);
            }
        }

        private String takeLine() {
            String taken = line.toString().strip();
            line.setLength(0);
            return taken;
        }

        private void appendText(String text) {
            if (text.isEmpty()) {
                return;
            }
            if (text.isBlank()) {
                appendSpace();
                return;
            }
            String value = text;
            if (line.length() == 0 || line.charAt(line.length() - 1) == ' ') {
                value = value.stripLeading();
            }
            line.append(value);
        }

        private void appendSpace() {
            if (line.length() > 0 && line.charAt(line.length() - 1) != ' ') {
                line.append(' ');
            }
        }

        private void appendCellSeparator() {
            String current = line.toString().stripTrailing();
            line.setLength(0);
            line.append(current);
            if (!current.isEmpty()) {
                line.append(" | ");
            }
        }
    }
}
