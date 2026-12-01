/*
 * JBoss, Home of Professional Open Source
 * Copyright 2017 Red Hat Inc. and/or its affiliates and other contributors
 * as indicated by the @authors tag. All rights reserved.
 * See the copyright.txt in the distribution for a
 * full listing of individual contributors.
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package org.aesh.readline.cursor;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.logging.Logger;

import org.aesh.readline.Buffer;
import org.aesh.terminal.Connection;
import org.aesh.terminal.formatting.Color;
import org.aesh.terminal.formatting.TerminalCharacter;
import org.aesh.terminal.formatting.TerminalColor;
import org.aesh.terminal.utils.ANSI;

/**
 * A command line. This line abstract commands spread-out on multiple lines.
 *
 * @author jdenise@redhat.com
 */
public class Line {

    /**
     * Lazy logger holder: creating the logger runs the JUL LoggerFinder
     * ServiceLoader scan over the whole class path, so it must stay out
     * of {@code <clinit>} (#410 follow-up). The only use is an
     * already-failing cursor action, so normal operation never
     * initializes it.
     */
    private static final class Log {
        static final Logger LOG = Logger.getLogger(Line.class.getName());
    }

    /**
     * A CursorAction is an action that modifies the cursor.
     */
    public abstract static class CursorAction {

        /**
         * Default constructor for CursorAction.
         */
        public CursorAction() {
        }

        /**
         * Applies this cursor action.
         */
        public abstract void apply();
    }

    /**
     * Move the cursor to a given index. It will take into account multilines to
     * retrieve the column/row of a given index.
     */
    public class MoveAction extends CursorAction {

        //private CursorTransaction transaction;
        private final int index;

        MoveAction(int index) {
            this.index = index;
        }

        @Override
        public void apply() {
            CursorLocation loc = buffer.getCursorLocator().locate(index, width);
            if (loc == null) {
                throw new RuntimeException("Null Location for " + index);
            }
            CursorLocation cursorLoc = buffer.getCursorLocator().locate(buffer.multiCursor(), width);
            int num = cursorLoc.getRow() - loc.getRow();
            if (num > 0) {
                moveUp(num);
            } else {
                moveDown(-num);
            }
            moveBackward(cursorLoc.getColumn());
            moveForward(loc.getColumn());
        }
    }

    /**
     * Move to the index and Colorize the character.
     */
    public class ColorizeAction extends CursorAction {

        private final Color text;
        private final Color background;
        private final int index;
        private final boolean bright;

        ColorizeAction(int index, Color text, Color background, boolean bright) {
            this.index = index;
            this.text = text;
            this.background = background;
            this.bright = bright;
        }

        @Override
        public void apply() {
            MoveAction move = new MoveAction(index);
            move.apply();
            char c = buffer.asString().charAt(index);
            // Usage of Intensity.BRIGHT breaks coloring on Windows.
            // Bold works on both windows and MacOSX, keeping BOLD for all for now.
            //if (OSUtils.IS_WINDOWS) {
            TerminalCharacter characterData = new TerminalCharacter(c, new TerminalColor(text, background));
            if (bright) {
                connection.write(ANSI.BOLD);
            } else {
                connection.write(ANSI.BOLD_OFF);
            }
            connection.write(characterData.toString());
            //} else {
            //   TerminalColor color = bright ? new TerminalColor(text, background, Color.Intensity.BRIGHT) : new TerminalColor(text, background);
            //   TerminalCharacter characterData = new TerminalCharacter(c, color);
            //  connection.stdoutHandler().accept(Parser.toCodePoints(characterData.toString()));
            //}
            moveBackward(1);
        }
    }

    /**
     * Move cursor backward.
     */
    public class MoveBackwardAction extends CursorAction {

        final int move;

        MoveBackwardAction(int move) {
            this.move = move;
        }

        @Override
        public void apply() {
            moveBackward(move);
        }
    }

    /**
     * Move cursor forward.
     */
    public class MoveForwardAction extends CursorAction {

        final int move;

        MoveForwardAction(int move) {
            this.move = move;
        }

        @Override
        public void apply() {
            moveForward(move);
        }
    }

    /**
     * Move cursor up.
     */
    public class MoveUpAction extends CursorAction {

        final int move;

        MoveUpAction(int move) {
            this.move = move;
        }

        @Override
        public void apply() {
            moveUp(move);
        }
    }

    /**
     * Move cursor down.
     */
    public class MoveDownAction extends CursorAction {

        final int move;

        MoveDownAction(int move) {
            this.move = move;
        }

        @Override
        public void apply() {
            moveDown(move);
        }
    }

    /**
     * A cursor transaction runs action. NB: At the end of a transaction, the
     * cursor is back to where it was before the transaction was run. A
     * transaction doesn't change the Aesh internal cursor/content states.
     */
    public class CursorTransaction {

        private final List<CursorAction> actions = new ArrayList<>();

        /**
         * Creates a new CursorTransaction with the specified list of actions.
         *
         * @param actions the list of cursor actions to execute in this transaction
         */
        CursorTransaction(List<CursorAction> actions) {
            this.actions.addAll(actions);
        }

        /**
         * Runs this cursor transaction. The cursor is saved before executing
         * actions and restored after all actions have been applied.
         */
        public void run() {
            saveCursor();
            try {
                for (CursorAction a : actions) {
                    try {
                        a.apply();
                    } catch (Exception ex) {
                        // Something went wrong, don't go any further
                        Log.LOG.fine("Exception in Cursor transaction: "
                                + ex.getLocalizedMessage());
                        break;
                    }
                }
            } finally {
                restoreCursor();
            }
        }
    }

    /**
     * Builder for CursorTransaction.
     */
    public class CursorTransactionBuilder {

        private final List<CursorAction> actions = new ArrayList<>();

        /**
         * Default constructor for CursorTransactionBuilder.
         */
        public CursorTransactionBuilder() {
        }

        /**
         * Adds a move action to move the cursor to the specified index.
         *
         * @param value the index to move the cursor to
         * @return this builder for method chaining
         */
        public CursorTransactionBuilder move(int value) {
            actions.add(new MoveAction(value));
            return this;
        }

        /**
         * Adds a colorize action to change the color of a character at the specified index.
         *
         * @param index the index of the character to colorize
         * @param text the text/foreground color
         * @param bg the background color
         * @param bright whether to use bright/bold styling
         * @return this builder for method chaining
         */
        public CursorTransactionBuilder colorize(int index, Color text, Color bg, boolean bright) {
            actions.add(new ColorizeAction(index, text, bg, bright));
            return this;
        }

        /**
         * Adds a move backward action to move the cursor backward by the specified amount.
         *
         * @param value the number of positions to move backward
         * @return this builder for method chaining
         */
        public CursorTransactionBuilder moveBackward(int value) {
            actions.add(new MoveBackwardAction(value));
            return this;
        }

        /**
         * Adds a move forward action to move the cursor forward by the specified amount.
         *
         * @param value the number of positions to move forward
         * @return this builder for method chaining
         */
        public CursorTransactionBuilder moveForward(int value) {
            actions.add(new MoveForwardAction(value));
            return this;
        }

        /**
         * Adds a move up action to move the cursor up by the specified number of rows.
         *
         * @param value the number of rows to move up
         * @return this builder for method chaining
         */
        public CursorTransactionBuilder moveUp(int value) {
            actions.add(new MoveUpAction(value));
            return this;
        }

        /**
         * Adds a move down action to move the cursor down by the specified number of rows.
         *
         * @param value the number of rows to move down
         * @return this builder for method chaining
         */
        public CursorTransactionBuilder moveDown(int value) {
            actions.add(new MoveDownAction(value));
            return this;
        }

        /**
         * Builds and returns the CursorTransaction with all added actions.
         * If the cursor location is invalidated, returns an empty transaction.
         *
         * @return the built CursorTransaction
         */
        public CursorTransaction build() {
            if (buffer.getCursorLocator().isLocationInvalidated()) {
                return new CursorTransaction(Collections.emptyList());
            } else {
                return new CursorTransaction(actions);
            }
        }
    }

    private final Buffer buffer;
    private final Connection connection;
    private final int width;

    /**
     * Creates a new Line instance representing a command line.
     *
     * @param buffer the buffer containing the line content
     * @param connection the terminal connection for cursor operations
     * @param width the terminal width in characters
     */
    public Line(Buffer buffer, Connection connection, int width) {
        this.buffer = buffer;
        this.connection = connection;
        this.width = width;
    }

    /**
     * Returns a string from the the cursor position to the end of the line. Takes into
     * account multiple lines.
     *
     * @return the substring from the cursor position to the end of the line
     */
    public String getLineFromCursor() {
        return buffer.asString().substring(buffer.multiCursor());
    }

    @Override
    public String toString() {
        return this.buffer.asString();
    }

    /**
     * Build a new builder.
     *
     * @return The builder.
     */
    public CursorTransactionBuilder newCursorTransactionBuilder() {
        return new CursorTransactionBuilder();
    }

    /**
     * Gets the cursor locator for this line's buffer.
     *
     * @return the cursor locator
     */
    public CursorLocator getCursorLocator() {
        return buffer.getCursorLocator();
    }

    /**
     * Gets the index of the character where the cursor is located.
     *
     * @return The selected character index.
     */
    public int getCurrentCharacterIndex() {
        return buffer.multiCursor();
    }

    /**
     * Returns a string from the beginning of the line to the cursor. Takes into
     * account multiple lines.
     *
     * @return the contents of the beginning of the line up to where the cursor is
     */
    public String getLineToCursor() {
        return buffer.asString().substring(0, buffer.multiCursor());
    }

    /**
     * Returns the character located at the cursor.
     *
     * @return The character.
     */
    public int getCharacterAtCursor() {
        return buffer.get(buffer.cursor());
    }

    /**
     * Returns the character at an arbitrary position
     *
     * @param position the position which a character is
     * @return the character at the given position
     */
    public char getCharacterAtPosition(int position) {
        return buffer.asString().charAt(position);
    }

    private void moveUp(int delta) {
        move(delta, 'A');
    }

    private void moveDown(int delta) {
        move(delta, 'B');
    }

    private void moveForward(int delta) {
        move(delta, 'C');
    }

    private void moveBackward(int delta) {
        move(delta, 'D');
    }

    private void move(int delta, char action) {
        if (delta > 0) {
            connection.stdoutHandler().accept(Buffer.moveNumberOfColumns(delta, action));
        }
    }

    private void saveCursor() {
        connection.write(ANSI.CURSOR_SAVE);
    }

    private void restoreCursor() {
        connection.write(ANSI.CURSOR_RESTORE);
    }

}
