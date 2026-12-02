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
package org.aesh.readline;

import java.util.EnumMap;
import java.util.List;
import java.util.Optional;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.logging.Logger;

import org.aesh.readline.action.Action;
import org.aesh.readline.action.ActionDecoder;
import org.aesh.readline.completion.Completion;
import org.aesh.readline.completion.impl.CompletionHandler;
import org.aesh.readline.completion.impl.SimpleCompletionHandler;
import org.aesh.readline.cursor.CursorListener;
import org.aesh.readline.editing.EditMode;
import org.aesh.readline.editing.EditModeBuilder;
import org.aesh.readline.history.History;
import org.aesh.readline.history.HistorySuggestionProvider;
import org.aesh.readline.history.InMemoryHistory;
import org.aesh.readline.prompt.Prompt;
import org.aesh.readline.suggestion.CompositeSuggestionProvider;
import org.aesh.readline.suggestion.SuggestionProvider;
import org.aesh.terminal.AbstractConnection;
import org.aesh.terminal.Attributes;
import org.aesh.terminal.Connection;
import org.aesh.terminal.Key;
import org.aesh.terminal.KeyAction;
import org.aesh.terminal.tty.Signal;
import org.aesh.terminal.tty.Size;
import org.aesh.terminal.utils.Config;
import org.aesh.terminal.utils.LoggerUtil;
import org.aesh.terminal.utils.Parser;

/**
 * Readline is a simple way to read a single input line from the terminal/shell/console.
 * Readline reads/writes from/to a {@link org.aesh.terminal.Connection}.
 * <p>
 * Readline is thread safe and will not accept new {@link org.aesh.readline.Readline#readline} calls
 * while currently reading input.
 */
public class Readline {

    /**
     * Lazy logger holder: creating the logger runs the JUL LoggerFinder
     * ServiceLoader scan over the whole class path, so it must stay out
     * of {@code <clinit>} — Readline classes load on every interactive
     * CLI startup (#410 follow-up). The only use is an already-failing
     * input processor path, so normal operation never initializes it.
     */
    private static final class Log {
        static final Logger LOGGER = LoggerUtil.getLogger(Readline.class.getName());
    }

    private final ActionDecoder decoder;
    private AeshInputProcessor inputProcessor;

    private final CompletionHandler<?> completionHandler;
    private EditMode editMode;
    private final History history;
    private SuggestionProvider suggestionProvider;

    /**
     * Creates a new Readline instance with default edit mode, in-memory history, and simple completion handler.
     */
    public Readline() {
        this(EditModeBuilder.builder().build());
    }

    /**
     * Creates a new Readline instance with the specified edit mode and in-memory history.
     *
     * @param editMode the edit mode to use (e.g., Emacs or Vi mode)
     */
    public Readline(EditMode editMode) {
        this(editMode, new InMemoryHistory(), null);
        history.enable();
    }

    /**
     * Creates a new Readline instance with the specified edit mode, history, and completion handler.
     *
     * @param editMode the edit mode to use (e.g., Emacs or Vi mode)
     * @param history the history implementation to use for command history
     * @param completionHandler the completion handler for tab completion, or null for default
     */
    public Readline(EditMode editMode, History history, CompletionHandler<?> completionHandler) {
        this.editMode = editMode;
        this.history = history;
        if (completionHandler == null)
            this.completionHandler = new SimpleCompletionHandler();
        else
            this.completionHandler = completionHandler;
        this.decoder = new ActionDecoder(this.editMode);
    }

    /**
     * Sets the suggestion provider for inline ghost text.
     * <p>
     * If history is available, a {@link HistorySuggestionProvider} is
     * automatically prepended so history suggestions take priority.
     *
     * @param provider the suggestion provider
     */
    public void setSuggestionProvider(SuggestionProvider provider) {
        if (history != null && provider != null) {
            this.suggestionProvider = new CompositeSuggestionProvider(
                    new HistorySuggestionProvider(history), provider);
        } else if (history != null) {
            this.suggestionProvider = new HistorySuggestionProvider(history);
        } else {
            this.suggestionProvider = provider;
        }
    }

    /**
     * Enables history-based ghost text suggestions without an additional provider.
     * Call this after construction if you want history suggestions but no
     * command-level suggestion provider.
     */
    public void enableHistorySuggestions() {
        if (history != null) {
            this.suggestionProvider = new HistorySuggestionProvider(history);
        }
    }

    /**
     * Returns the current input processor.
     *
     * @return the input processor, or null if not currently reading input
     */
    protected InputProcessor getInputProcessor() {
        return inputProcessor;
    }

    /**
     * Reads and processes input from the decoder until no more actions are available.
     */
    private void readInput() {
        synchronized (this) {
            while (true) {
                if (decoder.hasNext() && inputProcessor != null && !inputProcessor.paused) {
                    inputProcessor.parse(decoder.next());
                } else {
                    return;
                }
            }
        }
    }

    /**
     * Reads a line of input from the connection with a string prompt.
     *
     * @param conn the terminal connection to read from
     * @param prompt the prompt string to display
     * @param requestHandler the callback to receive the completed input line
     */
    public void readline(Connection conn, String prompt, Consumer<String> requestHandler) {
        readline(ReadlineRequest.builder().connection(conn).prompt(prompt)
                .requestHandler(requestHandler).build());
    }

    /**
     * Reads a line of input from the connection with a string prompt and completions.
     *
     * @param conn the terminal connection to read from
     * @param prompt the prompt string to display
     * @param requestHandler the callback to receive the completed input line
     * @param completions the list of completions for tab completion
     */
    public void readline(Connection conn, String prompt, Consumer<String> requestHandler,
            List<Completion> completions) {
        readline(ReadlineRequest.builder().connection(conn).prompt(prompt)
                .requestHandler(requestHandler).completions(completions).build());
    }

    /**
     * Reads a line of input from the connection with a Prompt object.
     *
     * @param conn the terminal connection to read from
     * @param prompt the prompt to display
     * @param requestHandler the callback to receive the completed input line
     */
    public void readline(Connection conn, Prompt prompt, Consumer<String> requestHandler) {
        readline(ReadlineRequest.builder().connection(conn).prompt(prompt)
                .requestHandler(requestHandler).build());
    }

    /**
     * Reads a line of input from the connection with a Prompt object and completions.
     *
     * @param conn the terminal connection to read from
     * @param prompt the prompt to display
     * @param requestHandler the callback to receive the completed input line
     * @param completions the list of completions for tab completion
     */
    public void readline(Connection conn, Prompt prompt, Consumer<String> requestHandler,
            List<Completion> completions) {
        readline(ReadlineRequest.builder().connection(conn).prompt(prompt)
                .requestHandler(requestHandler).completions(completions).build());
    }

    /**
     * Reads a line of input using a {@link ReadlineRequest} that encapsulates all parameters.
     * This is the preferred way to invoke readline when optional parameters are needed.
     *
     * <p>
     * Example usage:
     *
     * <pre>{@code
     * ReadlineRequest request = ReadlineRequest.builder()
     *         .connection(conn)
     *         .prompt(new Prompt("$ "))
     *         .requestHandler(line -> System.out.println("Got: " + line))
     *         .completions(myCompletions)
     *         .history(myHistory)
     *         .build();
     * readline.readline(request);
     * }</pre>
     *
     * @param request the readline request containing all parameters
     * @throws IllegalStateException if already reading a line
     */
    public void readline(ReadlineRequest request) {
        synchronized (this) {
            if (inputProcessor != null) {
                throw new IllegalStateException("Already reading a line");
            }
            // Enable history autosuggestions if requested and not already active
            if (request.historySuggestions() && suggestionProvider == null) {
                enableHistorySuggestions();
            }
            inputProcessor = new AeshInputProcessor(request.connection(), request.prompt(),
                    request.continuationPrompt(), request.requestHandler(),
                    request.completions(), request.preProcessors(),
                    request.history(), request.cursorListener(), request.flags());
            // Apply ghost text style if configured
            if (request.ghostTextStyleOn() != null && request.ghostTextStyleOff() != null) {
                inputProcessor.consoleBuffer.setGhostTextStyle(
                        request.ghostTextStyleOn(), request.ghostTextStyleOff());
            }
            inputProcessor.start();
            //inputProcessor can be set to null from the start() method
            if (inputProcessor != null)
                processInput();
        }
    }

    /**
     * Processes pending input from the decoder if an input processor is available.
     */
    private void processInput() {
        synchronized (this) {
            if (inputProcessor == null) {
                Log.LOGGER.warning("No inputprocessor in Readline.processInput");
            } else if (decoder.hasNext()) {
                readInput();
            }
        }
    }

    /**
     * AeshInputProcessor, default InputProcessor impl.
     * Used to parse the incoming input from the Connection until a value is returned.
     * A new instance of AeshInputProcessor is created for each readline.
     */
    private class AeshInputProcessor implements InputProcessor {
        private final Connection conn;

        private Consumer<Size> prevSizeHandler;
        private Consumer<Signal> prevSignalHandler;
        private final Consumer<String> requestHandler;
        private boolean paused;
        private final ConsoleBuffer consoleBuffer;
        private String returnValue;
        private final List<Function<String, Optional<String>>> preProcessors;
        private Attributes attributes;
        private final EnumMap<ReadlineFlag, Integer> flags;
        private boolean graphemeClusterModeActive;
        private boolean synchronizedOutputSupported;
        private boolean shellIntegrationEnabled;
        /**
         * Status rows currently rendered above the prompt. printAboveImpl
         * must move the cursor up over the rows that were RENDERED, not the
         * rows about to be rendered, or every add/remove/rewrap corrupts the
         * layout (#416).
         */
        private int renderedStatusRows;

        private AeshInputProcessor(
                Connection conn,
                Prompt prompt,
                Prompt continuationPrompt,
                Consumer<String> requestHandler,
                List<Completion> completions,
                List<Function<String, Optional<String>>> preProcessors,
                History newHistory, CursorListener listener, EnumMap<ReadlineFlag, Integer> flags) {

            completionHandler.clear();
            completionHandler.addCompletions(completions);
            consoleBuffer = new AeshConsoleBuffer(conn, prompt, continuationPrompt, editMode,
                    //use newHistory if its not null
                    newHistory != null ? newHistory : history,
                    completionHandler, true, listener);

            this.conn = conn;
            this.requestHandler = requestHandler;
            this.preProcessors = preProcessors;
            attributes = conn.attributes();
            this.flags = flags;
        }

        @Override
        public void finish(String s) {
            // Always buffer input between readline cycles in the decoder.
            // Never restore prevReadHandler — it may be null on the first
            // cycle, causing input to be silently dropped by Connection
            // implementations that lack an input queue (#233).
            conn.setStdinHandler(data -> {
                synchronized (Readline.this) {
                    decoder.add(data);
                }
            });
            conn.setSizeHandler(prevSizeHandler);
            conn.setSignalHandler(prevSignalHandler);
            conn.setPrintAboveHandler(null);
            decoder.setInputPeeker(null);
            synchronized (Readline.this) {
                // Guard against closed connection (e.g. EOF/Ctrl+D closes the
                // connection before finish() is called)
                try {
                    // Delete the rendered status rows so they do not stay
                    // frozen in the scrollback above the next session's
                    // prompt (#416). The accept-line and interrupt paths
                    // already deleted them while the cursor row was still
                    // known; this covers any remaining finish() caller
                    // where the buffer is intact.
                    deleteRenderedStatusRows(
                            consoleBuffer.buffer().cursorDisplayRow(conn.size().getWidth()));
                    // End synchronized output BEFORE closing the connection.
                    // Leaving BSU active without ESU causes the terminal to
                    // buffer all output indefinitely.
                    if (synchronizedOutputSupported)
                        conn.terminal().disableSynchronizedOutput();
                    if (graphemeClusterModeActive) {
                        conn.terminal().disableGraphemeClusterMode();
                        graphemeClusterModeActive = false;
                    }
                    //revert back to the old attributes
                    conn.setAttributes(attributes);
                } catch (Exception | java.io.IOError e) {
                    // Connection may already be closed (EOF), ignore cleanup errors.
                    // AbstractPosixTerminal.setAttributes wraps IOException in IOError,
                    // so we must catch IOError in addition to Exception.
                    graphemeClusterModeActive = false;
                }
                inputProcessor = null;
            }

            //call requestHandler with the output
            requestHandler.accept(s);
        }

        /**
         * Parse the event given
         *
         * @param event event
         */
        private void parse(KeyAction event) {
            Action action = editMode.parse(event);
            if (action != null) {
                synchronized (Readline.this) {
                    paused = true;
                }
                // Snapshot the line-end row before the action runs: the
                // accept-line action resets the buffer, so the row of the
                // (still visible) submitted line is only knowable now.
                int lineEndRow = consoleBuffer.buffer().endDisplayRow(conn.size().getWidth());
                if (synchronizedOutputSupported)
                    conn.terminal().enableSynchronizedOutput();
                action.accept(this);
                if (inputProcessor == null) {
                    // finish() was called (e.g. EndOfFile). Synchronized output
                    // was already disabled inside finish(). Just return.
                    return;
                }
                if (synchronizedOutputSupported)
                    conn.terminal().disableSynchronizedOutput();
                editMode.setPrevKey(event);
                if (this.returnValue() != null) {
                    consoleBuffer.clearGhostText();
                    // Delete the status rows before the line is submitted:
                    // the cursor sits at the line end (accept-line moved it
                    // there), and CSI M shifts the submitted line up into
                    // the freed rows without rewriting it. The cursor is
                    // then restored to the submitted line's last row so
                    // the newline below lands where the no-status path
                    // puts it (#416).
                    deleteRenderedStatusRows(lineEndRow);
                    conn.stdoutHandler().accept(Config.CR);
                    if (shellIntegrationEnabled)
                        conn.terminal().writeCommandStart();
                    finish(this.returnValue());
                } else {
                    showGhostTextIfApplicable();
                    consoleBuffer.renderRightPrompt();
                    synchronized (Readline.this) {
                        paused = false;
                    }
                    //some actions might call finish
                    if (inputProcessor != null)
                        processInput();
                }
            } else {
                if (Key.isPrintable(event.buffer()) && notInCommandNode()) {
                    this.buffer().writeChar((char) event.buffer().array()[0]);
                    showGhostTextIfApplicable();
                    consoleBuffer.renderRightPrompt();
                }
            }
        }

        private void showGhostTextIfApplicable() {
            if (suggestionProvider != null && consoleBuffer.buffer().length() > 0) {
                String bufferStr = Parser.fromCodePoints(consoleBuffer.buffer().multiLine());
                String suggestion = suggestionProvider.suggest(bufferStr);
                if (suggestion != null && !suggestion.isEmpty()) {
                    consoleBuffer.showGhostText(suggestion);
                }
            }
        }

        private boolean notInCommandNode() {
            return !(editMode.mode() == EditMode.Mode.VI &&
                    editMode.status() == EditMode.Status.COMMAND);
        }

        /**
         * Make a copy of Connection's current handlers and then use our own.
         */
        private void start() {
            prevSizeHandler = conn.sizeHandler();
            prevSignalHandler = conn.signalHandler();

            //we've made a backup of the current signal handler
            conn.setSignalHandler(signal -> {
                // Signals can arrive on the OS signal thread while the
                // reader thread is mid-redraw; hold the readline lock so
                // the interrupt cleanup cannot interleave with prompt or
                // printAbove rendering (#416). All locks involved are
                // re-entrant on the reader thread.
                synchronized (Readline.this) {
                    if (signal != null) {
                        switch (signal) {
                            case INT:
                                if (editMode.isInChainedAction()) {
                                    parse(Key.CTRL_C);
                                    break;
                                } else {
                                    int cursorRow = consoleBuffer.buffer()
                                            .cursorDisplayRow(conn.size().getWidth());
                                    if (attributes.getLocalFlag(Attributes.LocalFlag.ECHOCTL)) {
                                        conn.stdoutHandler().accept(new int[] { '^', 'C' });
                                    }
                                    boolean crEmitted = !flags.containsKey(ReadlineFlag.NO_PROMPT_REDRAW_ON_INTR);
                                    if (crEmitted) {
                                        conn.stdoutHandler().accept(Config.CR);
                                    }
                                    // Delete the rendered status rows AFTER
                                    // echoing ^C (so CSI M's reset to column 1
                                    // never overwrites the prompt) and account
                                    // for Config.CR having advanced the cursor
                                    // down one row (#416).
                                    deleteRenderedStatusRows(cursorRow + (crEmitted ? 1 : 0));
                                }
                                // User's signal handler runs first so that
                                // sub-command mode and other stateful handlers can
                                // decide how to handle the interrupt before the
                                // readline session ends. If the handler calls
                                // conn.close(), the cleanup writes in finish()
                                // will fail silently (logged at FINE level). (#251)
                                if (prevSignalHandler != null) {
                                    prevSignalHandler.accept(signal);
                                }
                                finish("");
                                break;
                            case CONT:
                                conn.enterRawMode();
                                // Re-enable Mode 2027 since terminal modes are lost during suspension
                                if (graphemeClusterModeActive) {
                                    conn.terminal().enableGraphemeClusterMode();
                                }
                                //just call resize since it will redraw the buffer and set size
                                resize(conn.size());
                                break;
                            case EOF:
                                parse(Key.CTRL_D);
                                //if inputHandler is null we send a signal to the previous handler)
                                /*
                                 * if (prevSignalHandler != null) {
                                 * prevSignalHandler.accept(signal);
                                 * }
                                 */
                                break;
                            default:
                                break;
                        }
                    }
                }
            });
            //make sure we refresh if we get a resize
            conn.setSizeHandler(this::resize);

            //setting attributes to previous values
            attributes = conn.enterRawMode();

            // Enable Mode 2027 for terminals that support grapheme cluster segmentation
            if (!flags.containsKey(ReadlineFlag.NO_GRAPHEME_CLUSTER_MODE)
                    && conn.terminal().supportsGraphemeClusterMode()) {
                conn.terminal().enableGraphemeClusterMode();
                graphemeClusterModeActive = true;
            }

            // Detect Mode 2026 (synchronized output) support
            if (!flags.containsKey(ReadlineFlag.NO_SYNCHRONIZED_OUTPUT)
                    && conn.terminal().supportsSynchronizedOutput()) {
                synchronizedOutputSupported = true;
            }

            // Detect OSC 133 shell integration support
            if (!flags.containsKey(ReadlineFlag.NO_SHELL_INTEGRATION)
                    && conn.terminal().supportsShellIntegration()) {
                shellIntegrationEnabled = true;
            }

            // Wire OSC 52 clipboard writes for kill/copy actions
            if (!flags.containsKey(ReadlineFlag.NO_CLIPBOARD)
                    && conn.terminal().supportsClipboard()) {
                consoleBuffer.pasteManager().setClipboardWriter(
                        codePoints -> conn.terminal().writeClipboard(new String(codePoints, 0, codePoints.length)));
            }

            //last, display prompt (with status lines above if any)
            if (shellIntegrationEnabled)
                conn.terminal().writePromptStart();
            if (synchronizedOutputSupported)
                conn.terminal().enableSynchronizedOutput();
            // Render status lines before the prompt
            java.util.List<String> statusMessages = java.util.Collections.emptyList();
            if (conn instanceof AbstractConnection) {
                statusMessages = ((AbstractConnection) conn).getStatusMessages();
                if (!statusMessages.isEmpty()) {
                    StringBuilder statusSb = new StringBuilder();
                    for (String msg : statusMessages) {
                        statusSb.append(msg).append("\033[K\n");
                    }
                    conn.write(statusSb.toString());
                }
            }
            renderedStatusRows = statusDisplayRows(conn.size().getWidth(), statusMessages);
            consoleBuffer.drawLine();
            consoleBuffer.renderRightPrompt();
            if (synchronizedOutputSupported)
                conn.terminal().disableSynchronizedOutput();
            if (shellIntegrationEnabled)
                conn.terminal().writePromptEnd();
            // Enable escape timeout disambiguation if the connection supports
            // non-blocking reads (Java 22+ with FFM). This allows the decoder
            // to distinguish bare ESC from the start of an escape sequence by
            // peeking at the input with a timeout.
            if (conn.supportsNonBlockingRead()) {
                decoder.setInputPeeker(conn::peek);
            } else {
                decoder.setInputPeeker(null);
            }

            // Enable printAbove — register handler that erases the prompt,
            // prints the text, and redraws the prompt + buffer.
            conn.setPrintAboveHandler(text -> {
                synchronized (Readline.this) {
                    printAboveImpl(text);
                }
            });

            //last process input, the readInput() can read/finish in one go
            //since EventDecoder might have queued up data
            conn.setStdinHandler(data -> {
                synchronized (Readline.this) {
                    decoder.add(data);
                }
                readInput();
            });
        }

        /**
         * Print text above the prompt and redraw status lines + prompt.
         * Must be called while holding the Readline.this lock.
         * <p>
         * The cursor moves up over the status rows that were previously
         * RENDERED (tracked in {@link #renderedStatusRows}), not the rows
         * about to be rendered: adding, removing, or re-wrapping status
         * lines changes the row count, and moving by the new count erases
         * output above the prompt or orphans old rows (#416). A null or
         * empty text re-renders the status block only; when nothing was
         * rendered and nothing is requested, this is a no-op.
         *
         * @param text the text to print above, or empty/null for status-only redraw
         */
        private void printAboveImpl(String text) {
            printAboveImpl(text, conn.size().getWidth());
        }

        /**
         * Width-taking variant: resize() must pass the NEW width from its
         * Size argument, because the connection may not report it yet.
         */
        private void printAboveImpl(String text, int width) {
            if (Readline.this.inputProcessor != AeshInputProcessor.this) {
                // This session already finished (or was replaced); a racing
                // printAbove captured the handler before finish() cleared it.
                return;
            }
            java.util.List<String> statusMessages = java.util.Collections.emptyList();
            if (conn instanceof AbstractConnection) {
                statusMessages = ((AbstractConnection) conn).getStatusMessages();
            }
            boolean hasText = text != null && !text.isEmpty();
            int newStatusRows = statusDisplayRows(width, statusMessages);

            if (!hasText && statusMessages.isEmpty() && renderedStatusRows == 0) {
                return;
            }

            Buffer buf = consoleBuffer.buffer();

            // Cursor display row (includes extra prompt lines for multi-line prompts)
            int cursorRow = buf.cursorDisplayRow(width);

            // Wrap in synchronized output to prevent flicker
            if (synchronizedOutputSupported)
                conn.terminal().enableSynchronizedOutput();

            // 1. Move cursor to the top of the RENDERED status+prompt area
            //    and erase down, so shrinking/removal clears old rows too.
            StringBuilder sb = new StringBuilder();
            int rowsUp = cursorRow + renderedStatusRows;
            if (rowsUp > 0) {
                sb.append("\033[").append(rowsUp).append('A');
            }
            sb.append('\r');
            sb.append("\033[J");

            // 2. Print the text (if any)
            if (hasText) {
                sb.append(text);
                if (!text.endsWith("\n")) {
                    sb.append('\n');
                }
            }

            // 3. Print status lines
            for (String msg : statusMessages) {
                sb.append(msg).append("\033[K\n");
            }

            conn.write(sb.toString());

            // 4. Redraw prompt + buffer (and restore any ghost text)
            consoleBuffer.clearGhostText();
            consoleBuffer.drawLineForceDisplay();
            consoleBuffer.renderRightPrompt();
            showGhostTextIfApplicable();

            renderedStatusRows = newStatusRows;

            if (synchronizedOutputSupported)
                conn.terminal().disableSynchronizedOutput();
        }

        /**
         * Display rows occupied by the status messages: wide characters
         * count display columns (not UTF-16 units) and embedded newlines
         * start a new row; each logical line wraps at the terminal width
         * and occupies at least one row.
         *
         * @param width the terminal width in columns
         * @param messages the status messages, ANSI-stripped here
         * @return the number of rendered rows
         */
        private int statusDisplayRows(int width, java.util.List<String> messages) {
            if (width <= 0) {
                return messages.size();
            }
            int rows = 0;
            for (String msg : messages) {
                String plain = Parser.stripAwayAnsiCodes(msg);
                int lineCols = 0;
                for (int i = 0, n = plain.length(); i < n;) {
                    int cp = plain.codePointAt(i);
                    i += Character.charCount(cp);
                    if (cp == '\n') {
                        rows += Math.max(1, (lineCols + width - 1) / width);
                        lineCols = 0;
                    } else {
                        int w = org.aesh.terminal.utils.WcWidth.width(cp);
                        if (w > 0) {
                            lineCols += w;
                        }
                    }
                }
                rows += Math.max(1, (lineCols + width - 1) / width);
            }
            return rows;
        }

        /**
         * Erase the rendered status rows with delete-line (CSI M): the rows
         * at the status top are deleted and everything below — including
         * the submitted prompt+line — shifts up unchanged, so finished
         * sessions leave the same scrollback as the no-status-line path
         * without any reprint (#416).
         * <p>
         * Must be called while the cursor is on the row given by
         * {@code cursorRow} (relative to the prompt's first row): the
         * cursor moves up over the rendered status rows, deletes them, and
         * moves back down to the row holding the content it started on.
         * Must be called while holding the Readline.this lock.
         *
         * @param cursorRow the cursor's display row, 0 = prompt's first row
         */
        private void deleteRenderedStatusRows(int cursorRow) {
            if (renderedStatusRows == 0) {
                return;
            }
            StringBuilder sb = new StringBuilder();
            int rowsUp = cursorRow + renderedStatusRows;
            if (rowsUp > 0) {
                sb.append("\033[").append(rowsUp).append('A');
            }
            sb.append("\033[").append(renderedStatusRows).append('M');
            if (cursorRow > 0) {
                // CSI M leaves the cursor at the status top, now holding
                // the former prompt row; move back down to the row the
                // cursor started on (the submitted line's last row).
                sb.append("\033[").append(cursorRow).append('B');
            }
            conn.write(sb.toString());
            renderedStatusRows = 0;
        }

        private void resize(Size size) {
            // WINCH thread: hold the readline lock so an async printAbove or
            // a signal redraw cannot interleave with this redraw (#416).
            synchronized (Readline.this) {
                if (Readline.this.inputProcessor != AeshInputProcessor.this) {
                    // This session already finished; a WINCH racing
                    // finish()'s handler restoration must not touch it.
                    return;
                }
                boolean hasStatus = renderedStatusRows > 0
                        || (conn instanceof AbstractConnection
                                && !((AbstractConnection) conn).getStatusMessages().isEmpty());
                if (hasStatus) {
                    // Single BSU/erase/redraw pass: update buffer width and
                    // let printAboveImpl redraw status lines + prompt + buffer
                    // together instead of double-redrawing (#416).
                    inputProcessor.consoleBuffer.setSize(size);
                    printAboveImpl(null, size.getWidth());
                    return;
                }
                //redraw the buffer when we resize
                if (synchronizedOutputSupported)
                    conn.terminal().enableSynchronizedOutput();
                if (inputProcessor.consoleBuffer.buffer().length() > 0) {
                    int[] buffer = inputProcessor.buffer().buffer().multiLine();
                    inputProcessor.consoleBuffer.setSize(size);
                    inputProcessor.consoleBuffer.replace(buffer);
                } else
                    inputProcessor.consoleBuffer.setSize(size);
                inputProcessor.consoleBuffer.renderRightPrompt();
                if (synchronizedOutputSupported)
                    conn.terminal().disableSynchronizedOutput();
            }
        }

        @Override
        public String returnValue() {
            return returnValue;
        }

        @Override
        public ConsoleBuffer buffer() {
            return consoleBuffer;
        }

        @Override
        public void setReturnValue(int[] in) {
            String input = Parser.fromCodePoints(in);
            if (preProcessors != null && !preProcessors.isEmpty()) {
                preProcessors.forEach(pre -> pre.apply(input).ifPresent(v -> returnValue = v));
            }
            if (returnValue == null)
                returnValue = input;
        }

        @Override
        public EditMode editMode() {
            return editMode;
        }

        @Override
        public void setEditMode(EditMode edit) {
            if (edit != null) {
                editMode = edit;
                decoder.setMappings(editMode);
            }
        }

        @Override
        public Connection connection() {
            return conn;
        }

        @Override
        public EnumMap<ReadlineFlag, Integer> flags() {
            return flags;
        }
    }

}
