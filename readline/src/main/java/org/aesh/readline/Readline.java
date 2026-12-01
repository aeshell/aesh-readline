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
                if (signal != null) {
                    switch (signal) {
                        case INT:
                            if (editMode.isInChainedAction()) {
                                parse(Key.CTRL_C);
                                break;
                            } else {
                                if (attributes.getLocalFlag(Attributes.LocalFlag.ECHOCTL)) {
                                    conn.stdoutHandler().accept(new int[] { '^', 'C' });
                                }
                                if (!flags.containsKey(ReadlineFlag.NO_PROMPT_REDRAW_ON_INTR)) {
                                    conn.stdoutHandler().accept(Config.CR);
                                }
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
            if (conn instanceof AbstractConnection) {
                java.util.List<String> statusMessages = ((AbstractConnection) conn).getStatusMessages();
                if (!statusMessages.isEmpty()) {
                    StringBuilder statusSb = new StringBuilder();
                    for (String msg : statusMessages) {
                        statusSb.append(msg).append("\033[K\n");
                    }
                    conn.write(statusSb.toString());
                }
            }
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
         *
         * @param text the text to print above, or empty/null for status-only redraw
         */
        private void printAboveImpl(String text) {
            java.util.List<String> statusMessages = java.util.Collections.emptyList();
            if (conn instanceof AbstractConnection) {
                statusMessages = ((AbstractConnection) conn).getStatusMessages();
            }
            boolean hasText = text != null && !text.isEmpty();
            boolean hasStatus = !statusMessages.isEmpty();

            if (!hasText && !hasStatus) {
                return;
            }

            int width = conn.size().getWidth();
            Buffer buf = consoleBuffer.buffer();

            // Cursor display row (includes extra prompt lines for multi-line prompts)
            int cursorRow = buf.cursorDisplayRow(width);

            // Status line rows (accounting for line wrapping and ANSI codes)
            int statusRows = 0;
            for (String msg : statusMessages) {
                int msgLen = Parser.stripAwayAnsiCodes(msg).length();
                statusRows += Math.max(1, (msgLen + width - 1) / width);
            }

            // Wrap in synchronized output to prevent flicker
            if (synchronizedOutputSupported)
                conn.terminal().enableSynchronizedOutput();

            // 1. Move cursor to the top of the status+prompt area and erase
            StringBuilder sb = new StringBuilder();
            int rowsUp = cursorRow + statusRows;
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

            // 4. Redraw prompt + buffer
            consoleBuffer.clearGhostText();
            consoleBuffer.drawLineForceDisplay();
            consoleBuffer.renderRightPrompt();

            if (synchronizedOutputSupported)
                conn.terminal().disableSynchronizedOutput();
        }

        private void resize(Size size) {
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
