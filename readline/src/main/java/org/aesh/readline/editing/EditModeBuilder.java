/*
 * JBoss, Home of Professional Open Source
 * Copyright 2014 Red Hat Inc. and/or its affiliates and other contributors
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
package org.aesh.readline.editing;

import java.io.InputStream;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.Map;

import org.aesh.readline.action.mappings.BackwardChar;
import org.aesh.readline.action.mappings.BeginningOfLine;
import org.aesh.readline.action.mappings.ChangeCaseChar;
import org.aesh.readline.action.mappings.CopyBackwardBigWord;
import org.aesh.readline.action.mappings.CopyBackwardWord;
import org.aesh.readline.action.mappings.CopyForwardBigWord;
import org.aesh.readline.action.mappings.CopyForwardWord;
import org.aesh.readline.action.mappings.CopyLine;
import org.aesh.readline.action.mappings.DeleteBackwardBigWord;
import org.aesh.readline.action.mappings.DeleteBackwardWord;
import org.aesh.readline.action.mappings.DeleteChar;
import org.aesh.readline.action.mappings.DeleteEndOfLine;
import org.aesh.readline.action.mappings.DeleteForwardBigWord;
import org.aesh.readline.action.mappings.DeleteForwardWord;
import org.aesh.readline.action.mappings.DeletePrevChar;
import org.aesh.readline.action.mappings.DeleteStartOfLine;
import org.aesh.readline.action.mappings.EndOfLine;
import org.aesh.readline.action.mappings.ForwardChar;
import org.aesh.readline.action.mappings.Interrupt;
import org.aesh.readline.action.mappings.MoveBackwardBigWord;
import org.aesh.readline.action.mappings.MoveBackwardWord;
import org.aesh.readline.action.mappings.MoveForwardBigWord;
import org.aesh.readline.action.mappings.MoveForwardWord;
import org.aesh.readline.action.mappings.NextHistory;
import org.aesh.readline.action.mappings.NoAction;
import org.aesh.readline.action.mappings.PrevHistory;
import org.aesh.readline.action.mappings.Undo;
import org.aesh.terminal.Device;
import org.aesh.terminal.Key;
import org.aesh.terminal.tty.local.DeviceBuilder;
import org.aesh.terminal.utils.Config;

/**
 * Builder for creating and configuring EditMode instances with key bindings and variables.
 *
 * @author <a href="mailto:spederse@redhat.com">Ståle W. Pedersen</a>
 */
public class EditModeBuilder {

    private final Map<int[], String> actions;

    private final Map<Variable, String> variables;

    private Device device;

    /**
     * Creates a new EditModeBuilder with the specified editing mode.
     *
     * @param mode the editing mode (EMACS or VI)
     */
    private EditModeBuilder(EditMode.Mode mode) {
        this();
        if (mode == EditMode.Mode.EMACS)
            variables.put(Variable.EDITING_MODE, "emacs");
        else
            variables.put(Variable.EDITING_MODE, "vi");
    }

    /**
     * Creates a new EditModeBuilder with default settings.
     */
    private EditModeBuilder() {
        actions = new HashMap<>();
        variables = new EnumMap<>(Variable.class);
    }

    /**
     * Creates a new EditModeBuilder instance with default settings.
     *
     * @return a new EditModeBuilder instance
     */
    public static EditModeBuilder builder() {
        return new EditModeBuilder();
    }

    /**
     * Creates a new EditModeBuilder instance with the specified editing mode.
     *
     * @param mode the editing mode (EMACS or VI)
     * @return a new EditModeBuilder instance configured with the specified mode
     */
    public static EditModeBuilder builder(EditMode.Mode mode) {
        return new EditModeBuilder(mode);
    }

    /**
     * Adds a key binding action to the builder.
     *
     * @param input the key input sequence
     * @param action the action name to bind to the input
     * @return this builder instance for method chaining
     */
    public EditModeBuilder addAction(int[] input, String action) {
        actions.put(input, action);
        return this;
    }

    /**
     * Adds a variable with its value to the builder.
     *
     * @param variable the variable to set
     * @param value the value for the variable
     * @return this builder instance for method chaining
     */
    public EditModeBuilder addVariable(Variable variable, String value) {
        variables.put(variable, value);
        return this;
    }

    /**
     * Parses an inputrc file from the given input stream and applies the settings to this builder.
     *
     * @param inputStream the input stream containing inputrc configuration
     * @return this builder instance for method chaining
     */
    public EditModeBuilder parseInputrc(InputStream inputStream) {
        InputrcParser.parseInputrc(inputStream, this);
        return this;
    }

    /**
     * Sets the terminal device for the builder.
     *
     * @param device the terminal device
     * @return this builder instance for method chaining
     */
    public EditModeBuilder device(Device device) {
        this.device = device;
        return this;
    }

    /**
     * Gets the value of a variable.
     *
     * @param variable the variable to retrieve
     * @return the value of the variable, or null if not set
     */
    public String getVariableValue(Variable variable) {
        return variables.get(variable);
    }

    /**
     * Builds a simple EditMode with minimal key bindings (only accept-line).
     *
     * @return a simple EditMode instance
     */
    public EditMode buildSimple() {
        Emacs simpleEmacs = new Emacs();
        simpleEmacs.clearDefaultActions();

        simpleEmacs.addAction(Key.ENTER, "accept-line");
        simpleEmacs.addAction(Key.ENTER_2, "accept-line");
        simpleEmacs.addAction(Key.CTRL_L, "accept-line");
        simpleEmacs.addAction(Key.CTRL_M, "accept-line");
        simpleEmacs.addAction(Key.CTRL_M_2, "accept-line");
        simpleEmacs.addAction(Key.SHIFT_ENTER, "accept-line");

        return simpleEmacs;
    }

    /**
     * Creates a simple EditMode with minimal key bindings (only accept-line).
     *
     * @return a simple EditMode instance
     * @deprecated Use {@link #buildSimple()} instead. This method will be removed in a future release.
     */
    @Deprecated
    public EditMode createSimple() {
        Emacs simpleEmacs = new Emacs();
        simpleEmacs.clearDefaultActions();

        simpleEmacs.addAction(Key.ENTER, "accept-line");
        simpleEmacs.addAction(Key.ENTER_2, "accept-line");
        simpleEmacs.addAction(Key.CTRL_L, "accept-line");
        simpleEmacs.addAction(Key.CTRL_M, "accept-line");

        return buildSimple();
    }

    /**
     * Builds an EditMode instance with all configured actions, variables, and device mappings.
     *
     * @return a fully configured EditMode instance (either Emacs or Vi based on the editing-mode variable)
     */
    public EditMode build() {
        String mode = variables.getOrDefault(Variable.EDITING_MODE, "emacs");
        if (device == null)
            device = DeviceBuilder.builder().build();
        if (mode.equals("vi")) {
            EditMode editMode = createDefaultViMode();
            actions.forEach(editMode::addAction);
            variables.forEach(editMode::addVariable);
            if (device != null)
                editMode.remapKeysFromDevice(device);
            return editMode;
        } else {
            EditMode editMode = createDefaultEmacsMode();
            actions.forEach(editMode::addAction);
            variables.forEach(editMode::addVariable);
            if (device != null)
                editMode.remapKeysFromDevice(device);
            return editMode;
        }
    }

    /**
     * Creates an EditMode instance with all configured actions, variables, and device mappings.
     *
     * @return a fully configured EditMode instance (either Emacs or Vi based on the editing-mode variable)
     * @deprecated Use {@link #build()} instead. This method will be removed in a future release.
     */
    @Deprecated
    public EditMode create() {
        return build();
    }

    /**
     * Creates an EditMode with default Emacs key bindings.
     *
     * @return an Emacs EditMode with default key bindings configured
     */
    private EditMode createDefaultEmacsMode() {
        Emacs emacs = new Emacs();

        emacs.addAction(Key.CTRL_A, "beginning-of-line");
        emacs.addAction(Key.CTRL_B, "backward-char");
        emacs.addAction(Key.CTRL_D, "delete-char");
        emacs.addAction(Key.CTRL_E, "end-of-line");
        emacs.addAction(Key.CTRL_F, "forward-char");
        emacs.addAction(Key.CTRL_H, "backward-delete-char");
        emacs.addAction(Key.CTRL_K, "kill-line");
        emacs.addAction(Key.CTRL_U, "unix-line-discard");
        emacs.addAction(Key.CTRL_J, "accept-line");
        emacs.addAction(Key.CTRL_M, "accept-line");
        emacs.addAction(Key.ENTER, "accept-line");
        emacs.addAction(Key.ENTER_2, "accept-line");
        emacs.addAction(Key.UP, "previous-history");
        emacs.addAction(Key.UP_2, "previous-history");
        emacs.addAction(Key.CTRL_P, "previous-history");
        emacs.addAction(Key.DOWN, "next-history");
        emacs.addAction(Key.DOWN_2, "next-history");
        emacs.addAction(Key.CTRL_N, "next-history");
        emacs.addAction(Key.LEFT, "backward-char");
        emacs.addAction(Key.LEFT_2, "backward-char");
        emacs.addAction(Key.RIGHT, "forward-char");
        emacs.addAction(Key.RIGHT_2, "forward-char");
        emacs.addAction(Key.BACKSPACE, "backward-delete-char");
        // Ctrl+H (8) is traditionally backspace — bind it on all platforms.
        // On Windows with VT input, Backspace sends 127 (DEL) instead of 8 (BS),
        // so bind both values to ensure Backspace works regardless of VT input mode.
        emacs.addAction(Key.CTRL_H, "backward-delete-char");
        if (!Config.isOSPOSIXCompatible()) {
            emacs.addAction(new int[] { 127 }, "backward-delete-char");
        }
        emacs.addAction(Key.DELETE, "delete-char");
        emacs.addAction(Key.CTRL_I, "complete");
        emacs.addAction(Key.CTRL_C, new Interrupt());
        emacs.addAction(Key.META_b, "backward-word");
        emacs.addAction(Key.META_c, "capitalize-word");
        emacs.addAction(Key.META_f, "forward-word");
        emacs.addAction(Key.META_d, "kill-word");
        emacs.addAction(Key.META_l, "downcase-word");
        emacs.addAction(Key.META_u, "upcase-word");
        emacs.addAction(Key.META_t, "transpose-words");
        emacs.addAction(Key.META_BACKSPACE, "backward-kill-word");
        emacs.addAction(Key.CTRL_T, "transpose-chars");
        emacs.addAction(Key.CTRL_W, "unix-word-rubout");
        emacs.addAction(Key.CTRL_X_CTRL_U, "undo");
        emacs.addAction(Key.UNIT_SEPARATOR, "undo");
        emacs.addAction(Key.CTRL_R, "fuzzy-reverse-search-history");
        emacs.addAction(Key.CTRL_S, "forward-search-history");
        emacs.addAction(Key.CTRL_L, "clear-screen"); //ctrl-l
        emacs.addAction(Key.ESC, "no-action");
        // Progressive keyboard twins: same actions as the legacy keys,
        // so behavior is identical until rebound. Only arrive when the
        // terminal was asked for disambiguated sequences.
        emacs.addAction(Key.CTRL_I_2, "complete");
        emacs.addAction(Key.CTRL_M_2, "accept-line");
        emacs.addAction(Key.SHIFT_ENTER, "accept-line");
        emacs.addAction(Key.ESC_2, "no-action");
        emacs.addAction(Key.CTRL_LEFT_SQUARE_BRACKET, "no-action");
        emacs.addAction(Key.CTRL_LEFT, "backward-word"); //ctrl-left
        emacs.addAction(Key.CTRL_RIGHT, "forward-char-or-accept-ghost-char");
        emacs.addAction(Key.META_RIGHT, "forward-word"); //alt-right
        emacs.addAction(Key.PGUP, "no-action"); //page-up
        emacs.addAction(Key.PGDOWN, "no-action"); //page-down
        if (Key.HOME.equalTo(Key.HOME_2.getKeyValues())) {
            emacs.addAction(Key.HOME, "beginning-of-line"); //home
            emacs.addAction(Key.HOME_3, "beginning-of-line"); //home
        } else {
            emacs.addAction(Key.HOME, "beginning-of-line"); //home
            emacs.addAction(Key.HOME_2, "beginning-of-line"); //home
            emacs.addAction(Key.HOME_3, "beginning-of-line"); //home
        }
        if (Key.END.equalTo(Key.END_2.getKeyValues())) {
            emacs.addAction(Key.END, "end-of-line"); //end
            emacs.addAction(Key.END_3, "end-of-line"); //end
        } else {
            emacs.addAction(Key.END, "end-of-line"); //end
            emacs.addAction(Key.END_2, "end-of-line"); //end
            emacs.addAction(Key.END_3, "end-of-line"); //end
        }
        emacs.addAction(Key.INSERT, "no-action"); //insert
        emacs.addAction(Key.META_CTRL_J, "vi-editing-mode"); //insert
        emacs.addAction(Key.CTRL_D, "eof"); //insert

        return emacs;
    }

    /**
     * Creates an EditMode with default Vi key bindings.
     *
     * @return a Vi EditMode with default key bindings configured
     */
    private EditMode createDefaultViMode() {
        Vi vi = new Vi();

        //we use raw mode which differentiate ctrl-j and ctrl-m/enter
        if (Key.ENTER.equals(Key.ENTER_2)) {
            vi.addActionGroup(Key.ENTER, new Vi.ActionStatusGroup(new Vi.ActionStatus[] {
                    new Vi.ActionStatus("accept-line", EditMode.Status.EDIT, EditMode.Status.EDIT),
                    new Vi.ActionStatus("accept-line", EditMode.Status.COMMAND, EditMode.Status.EDIT),
                    new Vi.ActionStatus("accept-line", EditMode.Status.DELETE, EditMode.Status.COMMAND),
                    new Vi.ActionStatus("accept-line", EditMode.Status.CHANGE, EditMode.Status.COMMAND) }));
            vi.addActionGroup(Key.CTRL_M, new Vi.ActionStatusGroup(new Vi.ActionStatus[] {
                    new Vi.ActionStatus("accept-line", EditMode.Status.EDIT, EditMode.Status.EDIT),
                    new Vi.ActionStatus("accept-line", EditMode.Status.COMMAND, EditMode.Status.EDIT),
                    new Vi.ActionStatus("accept-line", EditMode.Status.DELETE, EditMode.Status.COMMAND),
                    new Vi.ActionStatus("accept-line", EditMode.Status.CHANGE, EditMode.Status.COMMAND) }));
            // Progressive keyboard twins of Enter: same behavior until rebound.
            vi.addActionGroup(Key.CTRL_M_2, new Vi.ActionStatusGroup(new Vi.ActionStatus[] {
                    new Vi.ActionStatus("accept-line", EditMode.Status.EDIT, EditMode.Status.EDIT),
                    new Vi.ActionStatus("accept-line", EditMode.Status.COMMAND, EditMode.Status.EDIT),
                    new Vi.ActionStatus("accept-line", EditMode.Status.DELETE, EditMode.Status.COMMAND),
                    new Vi.ActionStatus("accept-line", EditMode.Status.CHANGE, EditMode.Status.COMMAND) }));
            vi.addActionGroup(Key.SHIFT_ENTER, new Vi.ActionStatusGroup(new Vi.ActionStatus[] {
                    new Vi.ActionStatus("accept-line", EditMode.Status.EDIT, EditMode.Status.EDIT),
                    new Vi.ActionStatus("accept-line", EditMode.Status.COMMAND, EditMode.Status.EDIT),
                    new Vi.ActionStatus("accept-line", EditMode.Status.DELETE, EditMode.Status.COMMAND),
                    new Vi.ActionStatus("accept-line", EditMode.Status.CHANGE, EditMode.Status.COMMAND) }));
        } else {
            vi.addActionGroup(Key.ENTER, new Vi.ActionStatusGroup(new Vi.ActionStatus[] {
                    new Vi.ActionStatus("accept-line", EditMode.Status.EDIT, EditMode.Status.EDIT),
                    new Vi.ActionStatus("accept-line", EditMode.Status.COMMAND, EditMode.Status.EDIT),
                    new Vi.ActionStatus("accept-line", EditMode.Status.DELETE, EditMode.Status.COMMAND),
                    new Vi.ActionStatus("accept-line", EditMode.Status.CHANGE, EditMode.Status.COMMAND) }));
            vi.addActionGroup(Key.ENTER_2, new Vi.ActionStatusGroup(new Vi.ActionStatus[] {
                    new Vi.ActionStatus("accept-line", EditMode.Status.EDIT, EditMode.Status.EDIT),
                    new Vi.ActionStatus("accept-line", EditMode.Status.COMMAND, EditMode.Status.EDIT),
                    new Vi.ActionStatus("accept-line", EditMode.Status.DELETE, EditMode.Status.COMMAND),
                    new Vi.ActionStatus("accept-line", EditMode.Status.CHANGE, EditMode.Status.COMMAND) }));
            vi.addActionGroup(Key.CTRL_M, new Vi.ActionStatusGroup(new Vi.ActionStatus[] {
                    new Vi.ActionStatus("accept-line", EditMode.Status.EDIT, EditMode.Status.EDIT),
                    new Vi.ActionStatus("accept-line", EditMode.Status.COMMAND, EditMode.Status.EDIT),
                    new Vi.ActionStatus("accept-line", EditMode.Status.DELETE, EditMode.Status.COMMAND),
                    new Vi.ActionStatus("accept-line", EditMode.Status.CHANGE, EditMode.Status.COMMAND) }));
            // Progressive keyboard twins of Enter: same behavior until rebound.
            vi.addActionGroup(Key.CTRL_M_2, new Vi.ActionStatusGroup(new Vi.ActionStatus[] {
                    new Vi.ActionStatus("accept-line", EditMode.Status.EDIT, EditMode.Status.EDIT),
                    new Vi.ActionStatus("accept-line", EditMode.Status.COMMAND, EditMode.Status.EDIT),
                    new Vi.ActionStatus("accept-line", EditMode.Status.DELETE, EditMode.Status.COMMAND),
                    new Vi.ActionStatus("accept-line", EditMode.Status.CHANGE, EditMode.Status.COMMAND) }));
            vi.addActionGroup(Key.SHIFT_ENTER, new Vi.ActionStatusGroup(new Vi.ActionStatus[] {
                    new Vi.ActionStatus("accept-line", EditMode.Status.EDIT, EditMode.Status.EDIT),
                    new Vi.ActionStatus("accept-line", EditMode.Status.COMMAND, EditMode.Status.EDIT),
                    new Vi.ActionStatus("accept-line", EditMode.Status.DELETE, EditMode.Status.COMMAND),
                    new Vi.ActionStatus("accept-line", EditMode.Status.CHANGE, EditMode.Status.COMMAND) }));
        }

        vi.addActionGroup(Key.CTRL_C, new Vi.ActionStatusGroup(new Vi.ActionStatus[] {
                new Vi.ActionStatus(new Interrupt(), EditMode.Status.EDIT, EditMode.Status.EDIT),
                new Vi.ActionStatus(new Interrupt(), EditMode.Status.COMMAND, EditMode.Status.EDIT),
                new Vi.ActionStatus(new Interrupt(), EditMode.Status.CHANGE, EditMode.Status.EDIT),
                new Vi.ActionStatus(new Interrupt(), EditMode.Status.CHANGE, EditMode.Status.EDIT),
        }));
        //TODO: EOF
        //vi.addAction(Key.CTRL_D, EOF);
        //TODO: change to emacs mode:
        //vi.addAction/Key.CTRL_E, emacs_edit_mode
        vi.addAction(Key.CTRL_I, "complete"); //tab
        vi.addAction(Key.CTRL_I_2, "complete"); //tab, disambiguated
        vi.addAction(Key.CTRL_L, "clear-screen"); //ctrl-l
        vi.addAction(Key.CTRL_Z, new NoAction());
        vi.addAction(Key.CTRL_J, "accept-line");

        //search
        vi.addAction(Key.CTRL_R, "fuzzy-reverse-search-history");
        vi.addAction(Key.CTRL_S, "forward-search-history");

        //edit
        vi.addActionGroup(Key.ESC, new Vi.ActionStatusGroup(new Vi.ActionStatus[] {
                new Vi.ActionStatus(new BackwardChar(), EditMode.Status.EDIT, EditMode.Status.COMMAND),
                new Vi.ActionStatus(new NoAction(), EditMode.Status.COMMAND, EditMode.Status.COMMAND),
                new Vi.ActionStatus(new BackwardChar(), EditMode.Status.CHANGE, EditMode.Status.COMMAND),
                new Vi.ActionStatus(new NoAction(), EditMode.Status.DELETE, EditMode.Status.COMMAND),
                new Vi.ActionStatus(new NoAction(), EditMode.Status.REPLACE, EditMode.Status.COMMAND),
                new Vi.ActionStatus(new NoAction(), EditMode.Status.YANK, EditMode.Status.COMMAND),
        }));
        // Progressive keyboard twins of ESC: same behavior until rebound.
        vi.addActionGroup(Key.ESC_2, new Vi.ActionStatusGroup(new Vi.ActionStatus[] {
                new Vi.ActionStatus(new BackwardChar(), EditMode.Status.EDIT, EditMode.Status.COMMAND),
                new Vi.ActionStatus(new NoAction(), EditMode.Status.COMMAND, EditMode.Status.COMMAND),
                new Vi.ActionStatus(new BackwardChar(), EditMode.Status.CHANGE, EditMode.Status.COMMAND),
                new Vi.ActionStatus(new NoAction(), EditMode.Status.DELETE, EditMode.Status.COMMAND),
                new Vi.ActionStatus(new NoAction(), EditMode.Status.REPLACE, EditMode.Status.COMMAND),
                new Vi.ActionStatus(new NoAction(), EditMode.Status.YANK, EditMode.Status.COMMAND),
        }));
        vi.addActionGroup(Key.CTRL_LEFT_SQUARE_BRACKET, new Vi.ActionStatusGroup(new Vi.ActionStatus[] {
                new Vi.ActionStatus(new BackwardChar(), EditMode.Status.EDIT, EditMode.Status.COMMAND),
                new Vi.ActionStatus(new NoAction(), EditMode.Status.COMMAND, EditMode.Status.COMMAND),
                new Vi.ActionStatus(new BackwardChar(), EditMode.Status.CHANGE, EditMode.Status.COMMAND),
                new Vi.ActionStatus(new NoAction(), EditMode.Status.DELETE, EditMode.Status.COMMAND),
                new Vi.ActionStatus(new NoAction(), EditMode.Status.REPLACE, EditMode.Status.COMMAND),
                new Vi.ActionStatus(new NoAction(), EditMode.Status.YANK, EditMode.Status.COMMAND),
        }));
        vi.addActionGroup(Key.d, new Vi.ActionStatusGroup(new Vi.ActionStatus[] {
                new Vi.ActionStatus(new NoAction(), EditMode.Status.COMMAND, EditMode.Status.DELETE),
                new Vi.ActionStatus("kill-whole-line", EditMode.Status.DELETE, EditMode.Status.COMMAND),
        }));
        vi.addActionGroup(Key.c, new Vi.ActionStatusGroup(new Vi.ActionStatus[] {
                new Vi.ActionStatus(new NoAction(), EditMode.Status.COMMAND, EditMode.Status.CHANGE),
                new Vi.ActionStatus("kill-whole-line", EditMode.Status.CHANGE, EditMode.Status.EDIT),
        }));
        vi.addActionGroup(Key.y, new Vi.ActionStatusGroup(new Vi.ActionStatus[] {
                new Vi.ActionStatus(new NoAction(), EditMode.Status.COMMAND, EditMode.Status.YANK),
                new Vi.ActionStatus(new CopyLine(), EditMode.Status.YANK, EditMode.Status.COMMAND),
        }));

        vi.addAction(Key.s, "delete-char", EditMode.Status.COMMAND, EditMode.Status.EDIT);
        vi.addAction(Key.S, "kill-whole-line", EditMode.Status.COMMAND, EditMode.Status.EDIT); //S
        vi.addAction(Key.D, new DeleteEndOfLine(true), EditMode.Status.COMMAND,
                EditMode.Status.COMMAND, EditMode.Status.DELETE); //D
        vi.addAction(Key.C, new DeleteEndOfLine(), EditMode.Status.COMMAND,
                EditMode.Status.EDIT, EditMode.Status.CHANGE); //C
        vi.addAction(Key.a, "forward-char", EditMode.Status.COMMAND, EditMode.Status.EDIT);
        vi.addAction(Key.A, "end-of-line", EditMode.Status.COMMAND, EditMode.Status.EDIT); //A
        vi.addAction(Key.x, new DeleteChar(), EditMode.Status.COMMAND,
                EditMode.Status.COMMAND, EditMode.Status.DELETE); //x
        vi.addAction(Key.X, new DeletePrevChar(), EditMode.Status.COMMAND,
                EditMode.Status.COMMAND, EditMode.Status.DELETE); //X
        vi.addAction(Key.P, "yank", EditMode.Status.COMMAND, EditMode.Status.COMMAND); //p
        vi.addAction(Key.p, "yank-after", EditMode.Status.COMMAND, EditMode.Status.COMMAND); //p
        vi.addAction(Key.i, new NoAction(), EditMode.Status.COMMAND, EditMode.Status.EDIT); //i
        vi.addAction(Key.I, "beginning-of-line", EditMode.Status.COMMAND, EditMode.Status.EDIT); //I
        vi.addAction(Key.TILDE, new ChangeCaseChar(), EditMode.Status.COMMAND,
                EditMode.Status.COMMAND, EditMode.Status.CHANGE); //~

        //replace
        vi.addAction(Key.r, new NoAction(), EditMode.Status.COMMAND, EditMode.Status.REPLACE); //r

        //movement
        vi.addActionGroup(Key.h, new Vi.ActionStatusGroup(new Vi.ActionStatus[] {
                new Vi.ActionStatus(new BackwardChar(), EditMode.Status.COMMAND, EditMode.Status.COMMAND),
                new Vi.ActionStatus(new DeletePrevChar(), EditMode.Status.DELETE, EditMode.Status.COMMAND),
                new Vi.ActionStatus(new DeletePrevChar(), EditMode.Status.CHANGE, EditMode.Status.EDIT),
        }));
        vi.addActionGroup(Key.l, new Vi.ActionStatusGroup(new Vi.ActionStatus[] {
                new Vi.ActionStatus(new ForwardChar(), EditMode.Status.COMMAND, EditMode.Status.COMMAND),
                new Vi.ActionStatus(new DeleteChar(), EditMode.Status.DELETE, EditMode.Status.COMMAND),
                new Vi.ActionStatus(new DeleteChar(), EditMode.Status.CHANGE, EditMode.Status.EDIT),
        }));
        vi.addActionGroup(Key.b, new Vi.ActionStatusGroup(new Vi.ActionStatus[] {
                new Vi.ActionStatus(new MoveBackwardWord(true), EditMode.Status.COMMAND, EditMode.Status.COMMAND),
                new Vi.ActionStatus(new DeleteBackwardWord(true), EditMode.Status.DELETE, EditMode.Status.COMMAND),
                new Vi.ActionStatus(new CopyBackwardWord(true), EditMode.Status.YANK, EditMode.Status.COMMAND),
                new Vi.ActionStatus(new DeleteBackwardWord(true), EditMode.Status.CHANGE, EditMode.Status.EDIT),
        }));
        vi.addActionGroup(Key.w, new Vi.ActionStatusGroup(new Vi.ActionStatus[] {
                new Vi.ActionStatus(new MoveForwardWord(true), EditMode.Status.COMMAND, EditMode.Status.COMMAND),
                new Vi.ActionStatus(new DeleteForwardWord(true), EditMode.Status.DELETE, EditMode.Status.COMMAND),
                new Vi.ActionStatus(new CopyForwardWord(true), EditMode.Status.YANK, EditMode.Status.COMMAND),
                new Vi.ActionStatus(new DeleteForwardWord(true, EditMode.Status.CHANGE),
                        EditMode.Status.CHANGE, EditMode.Status.EDIT),
        }));
        vi.addActionGroup(Key.B, new Vi.ActionStatusGroup(new Vi.ActionStatus[] {
                new Vi.ActionStatus(new MoveBackwardBigWord(), EditMode.Status.COMMAND, EditMode.Status.COMMAND),
                new Vi.ActionStatus(new DeleteBackwardBigWord(), EditMode.Status.DELETE, EditMode.Status.COMMAND),
                new Vi.ActionStatus(new CopyBackwardBigWord(true), EditMode.Status.YANK, EditMode.Status.COMMAND),
                new Vi.ActionStatus(new DeleteBackwardBigWord(), EditMode.Status.CHANGE, EditMode.Status.EDIT),
        }));
        vi.addActionGroup(Key.W, new Vi.ActionStatusGroup(new Vi.ActionStatus[] {
                new Vi.ActionStatus(new MoveForwardBigWord(), EditMode.Status.COMMAND, EditMode.Status.COMMAND),
                new Vi.ActionStatus(new DeleteForwardBigWord(), EditMode.Status.DELETE, EditMode.Status.COMMAND),
                new Vi.ActionStatus(new CopyForwardBigWord(true), EditMode.Status.YANK, EditMode.Status.COMMAND),
                new Vi.ActionStatus(new DeleteForwardBigWord(), EditMode.Status.CHANGE, EditMode.Status.EDIT),
        }));
        vi.addActionGroup(Key.ZERO, new Vi.ActionStatusGroup(new Vi.ActionStatus[] {
                new Vi.ActionStatus(new BeginningOfLine(), EditMode.Status.COMMAND, EditMode.Status.COMMAND),
                new Vi.ActionStatus(new DeleteStartOfLine(), EditMode.Status.DELETE, EditMode.Status.COMMAND),
                new Vi.ActionStatus(new DeleteStartOfLine(), EditMode.Status.CHANGE, EditMode.Status.EDIT),
        }));

        vi.addActionGroup(Key.DOLLAR, new Vi.ActionStatusGroup(new Vi.ActionStatus[] {
                new Vi.ActionStatus(new EndOfLine(), EditMode.Status.COMMAND, EditMode.Status.COMMAND),
                new Vi.ActionStatus("kill-line", EditMode.Status.DELETE, EditMode.Status.COMMAND),
                new Vi.ActionStatus("kill-line", EditMode.Status.CHANGE, EditMode.Status.EDIT),
        }));

        vi.addAction(Key.k, "previous-history", EditMode.Status.COMMAND, EditMode.Status.COMMAND); //h
        vi.addAction(Key.MINUS, "previous-history", EditMode.Status.COMMAND, EditMode.Status.COMMAND); //-
        vi.addAction(Key.j, "next-history", EditMode.Status.COMMAND, EditMode.Status.COMMAND); //l
        vi.addAction(Key.SPACE, "forward-char", EditMode.Status.COMMAND, EditMode.Status.COMMAND); //space

        //repeat
        vi.addAction(Key.PERIOD, new NoAction(), EditMode.Status.COMMAND, EditMode.Status.REPEAT); //.
        //undo
        vi.addAction(Key.u, new Undo(), EditMode.Status.COMMAND, EditMode.Status.COMMAND); //u
        //backspace
        vi.addAction(Key.BACKSPACE, "backward-delete-char", EditMode.Status.EDIT, EditMode.Status.EDIT);
        vi.addAction(Key.CTRL_H, "backward-delete-char", EditMode.Status.EDIT, EditMode.Status.EDIT);
        if (!Config.isOSPOSIXCompatible()) {
            // Windows with VT input sends 127 (DEL) for Backspace
            vi.addAction(new int[] { 127 }, "backward-delete-char");
        }
        //movement
        if (Key.RIGHT.equalTo(Key.RIGHT_2.getKeyValues())) {
            vi.addActionGroup(Key.RIGHT, new Vi.ActionStatusGroup(new Vi.ActionStatus[] {
                    new Vi.ActionStatus(new ForwardChar(), EditMode.Status.COMMAND, EditMode.Status.COMMAND),
                    new Vi.ActionStatus(new ForwardChar(), EditMode.Status.EDIT, EditMode.Status.EDIT) }));
        } else {
            vi.addActionGroup(Key.RIGHT, new Vi.ActionStatusGroup(new Vi.ActionStatus[] {
                    new Vi.ActionStatus(new ForwardChar(), EditMode.Status.COMMAND, EditMode.Status.COMMAND),
                    new Vi.ActionStatus(new ForwardChar(), EditMode.Status.EDIT, EditMode.Status.EDIT) }));
            vi.addActionGroup(Key.RIGHT_2, new Vi.ActionStatusGroup(new Vi.ActionStatus[] {
                    new Vi.ActionStatus(new ForwardChar(), EditMode.Status.COMMAND, EditMode.Status.COMMAND),
                    new Vi.ActionStatus(new ForwardChar(), EditMode.Status.EDIT, EditMode.Status.EDIT) }));
        }
        if (Key.LEFT.equalTo(Key.LEFT_2.getKeyValues())) {
            vi.addActionGroup(Key.LEFT, new Vi.ActionStatusGroup(new Vi.ActionStatus[] {
                    new Vi.ActionStatus(new BackwardChar(), EditMode.Status.COMMAND, EditMode.Status.COMMAND),
                    new Vi.ActionStatus(new BackwardChar(), EditMode.Status.EDIT, EditMode.Status.EDIT) }));
        } else {
            vi.addActionGroup(Key.LEFT, new Vi.ActionStatusGroup(new Vi.ActionStatus[] {
                    new Vi.ActionStatus(new BackwardChar(), EditMode.Status.COMMAND, EditMode.Status.COMMAND),
                    new Vi.ActionStatus(new BackwardChar(), EditMode.Status.EDIT, EditMode.Status.EDIT) }));
            vi.addActionGroup(Key.LEFT_2, new Vi.ActionStatusGroup(new Vi.ActionStatus[] {
                    new Vi.ActionStatus(new BackwardChar(), EditMode.Status.COMMAND, EditMode.Status.COMMAND),
                    new Vi.ActionStatus(new BackwardChar(), EditMode.Status.EDIT, EditMode.Status.EDIT) }));
        }
        if (Key.UP.equalTo(Key.UP_2.getKeyValues())) {
            vi.addActionGroup(Key.UP, new Vi.ActionStatusGroup(new Vi.ActionStatus[] {
                    new Vi.ActionStatus(new PrevHistory(), EditMode.Status.COMMAND, EditMode.Status.COMMAND),
                    new Vi.ActionStatus(new PrevHistory(), EditMode.Status.EDIT, EditMode.Status.EDIT) }));
        } else {
            vi.addActionGroup(Key.UP, new Vi.ActionStatusGroup(new Vi.ActionStatus[] {
                    new Vi.ActionStatus(new PrevHistory(), EditMode.Status.COMMAND, EditMode.Status.COMMAND),
                    new Vi.ActionStatus(new PrevHistory(), EditMode.Status.EDIT, EditMode.Status.EDIT) }));
            vi.addActionGroup(Key.UP_2, new Vi.ActionStatusGroup(new Vi.ActionStatus[] {
                    new Vi.ActionStatus(new PrevHistory(), EditMode.Status.COMMAND, EditMode.Status.COMMAND),
                    new Vi.ActionStatus(new PrevHistory(), EditMode.Status.EDIT, EditMode.Status.EDIT)
            }));

        }
        if (Key.DOWN.equalTo(Key.DOWN_2.getKeyValues())) {
            vi.addActionGroup(Key.DOWN, new Vi.ActionStatusGroup(new Vi.ActionStatus[] {
                    new Vi.ActionStatus(new NextHistory(), EditMode.Status.COMMAND, EditMode.Status.COMMAND),
                    new Vi.ActionStatus(new NextHistory(), EditMode.Status.EDIT, EditMode.Status.EDIT) }));
        } else {
            vi.addActionGroup(Key.DOWN, new Vi.ActionStatusGroup(new Vi.ActionStatus[] {
                    new Vi.ActionStatus(new NextHistory(), EditMode.Status.COMMAND, EditMode.Status.COMMAND),
                    new Vi.ActionStatus(new NextHistory(), EditMode.Status.EDIT, EditMode.Status.EDIT) }));
            vi.addActionGroup(Key.DOWN_2, new Vi.ActionStatusGroup(new Vi.ActionStatus[] {
                    new Vi.ActionStatus(new NextHistory(), EditMode.Status.COMMAND, EditMode.Status.COMMAND),
                    new Vi.ActionStatus(new NextHistory(), EditMode.Status.EDIT, EditMode.Status.EDIT) }));
        }
        if (Key.HOME.equalTo(Key.HOME_2.getKeyValues())) {
            vi.addAction(Key.HOME, new BeginningOfLine(), EditMode.Status.EDIT, EditMode.Status.EDIT);
            vi.addAction(Key.HOME_3, new BeginningOfLine(), EditMode.Status.EDIT, EditMode.Status.EDIT);
        } else {
            vi.addAction(Key.HOME, new BeginningOfLine(), EditMode.Status.EDIT, EditMode.Status.EDIT);
            vi.addAction(Key.HOME_2, new BeginningOfLine(), EditMode.Status.EDIT, EditMode.Status.EDIT);
            vi.addAction(Key.HOME_3, new BeginningOfLine(), EditMode.Status.EDIT, EditMode.Status.EDIT);
        }
        if (Key.END.equalTo(Key.END_2.getKeyValues())) {
            vi.addAction(Key.END, new EndOfLine(), EditMode.Status.EDIT, EditMode.Status.EDIT);
            vi.addAction(Key.END_3, new EndOfLine(), EditMode.Status.EDIT, EditMode.Status.EDIT);
        } else {
            vi.addAction(Key.END, new EndOfLine(), EditMode.Status.EDIT, EditMode.Status.EDIT);
            vi.addAction(Key.END_2, new EndOfLine(), EditMode.Status.EDIT, EditMode.Status.EDIT);
            vi.addAction(Key.END_3, new EndOfLine(), EditMode.Status.EDIT, EditMode.Status.EDIT);
        }

        vi.addAction(Key.CTRL_UP, new EndOfLine(), EditMode.Status.EDIT, EditMode.Status.EDIT);
        vi.addAction(Key.CTRL_DOWN, new BeginningOfLine(), EditMode.Status.EDIT, EditMode.Status.EDIT);
        vi.addAction(Key.CTRL_LEFT, new MoveBackwardBigWord(), EditMode.Status.EDIT, EditMode.Status.EDIT);
        vi.addAction(Key.CTRL_RIGHT, new MoveForwardBigWord(), EditMode.Status.EDIT, EditMode.Status.EDIT);

        vi.addAction(Key.DELETE, "delete-char", EditMode.Status.EDIT, EditMode.Status.EDIT);

        vi.addAction(Key.CTRL_E, "emacs-editing-mode", EditMode.Status.EDIT, EditMode.Status.EDIT);
        vi.addAction(Key.CTRL_E, "emacs-editing-mode", EditMode.Status.COMMAND, EditMode.Status.COMMAND);

        return vi;
    }

}
