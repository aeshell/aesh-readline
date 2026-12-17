# Makefile for building aesh-console.dll (Windows JNI library)
#
# Cross-compile from Linux (x86_64):
#   make JAVA_HOME=/path/to/jdk
#
# The shipped x86_64 DLL links msvcrt.dll (Debian's mingw-w64 default). Newer
# mingw-w64 toolchains (e.g. Homebrew's) default to UCRT; keep msvcrt with:
#   make CC="x86_64-w64-mingw32-gcc -mcrtdll=msvcrt-os" JAVA_HOME=/path/to/jdk
#
# Cross-compile from Linux (aarch64): Debian's mingw-w64 has no aarch64
# target; use the llvm-mingw toolchain, either installed locally or via
# its container image:
#   podman run --rm -v "$PWD:/src:Z" \
#     -v "/path/to/jdk/include:/jdk-include:Z" \
#     mstorsjo/llvm-mingw:latest /bin/bash -c \
#     "cd /src && make CC=aarch64-w64-mingw32-clang ARCH=aarch64 \
#      JNI_INCLUDE=-I/jdk-include && make install ARCH=aarch64"
#
# Native compile on Windows with MinGW-w64:
#   make CC=gcc JAVA_HOME=C:/path/to/jdk
#
# Required: JAVA_HOME must point to a JDK with include/jni.h

# Plain assignment, not ?=: make predefines CC=cc, and ?= will not override
# a built-in default, silently picking the host compiler (which then fails
# on the win32/jni_md.h shim's __declspec). Command-line CC= still wins.
CC = x86_64-w64-mingw32-gcc
# NOTE: --noexecstack is an ELF-only option and fails on the PE linker.
# --nxcompat is the Windows equivalent (marks the DLL DEP-compatible).
NXCOMPAT ?= -Wl,--nxcompat
CFLAGS = -shared -O2 -Wall -Wextra -Werror -Wno-unused-parameter $(NXCOMPAT)

# JDK includes: prefer the JDK's own win32 jni_md.h over the local shim.
# The local ./win32/jni_md.h is a minimal fallback for cross-compilation
# environments where the JDK's win32 include is not available.
JNI_INCLUDE = -I$(JAVA_HOME)/include
ifneq ($(wildcard $(JAVA_HOME)/include/win32/jni_md.h),)
    JNI_INCLUDE += -I$(JAVA_HOME)/include/win32
else
    JNI_INCLUDE += -I./win32
endif

OUTPUT = aesh-console.dll
SOURCE = WinConsoleNative.c

# Architecture detection for resource directory
ARCH ?= x86_64
RESOURCE_DIR = ../resources/native/windows-$(ARCH)

.PHONY: all clean install

all: $(OUTPUT)

$(OUTPUT): $(SOURCE)
	$(CC) $(CFLAGS) $(JNI_INCLUDE) -o $@ $< -lkernel32

install: $(OUTPUT)
	mkdir -p $(RESOURCE_DIR)
	cp $(OUTPUT) $(RESOURCE_DIR)/

clean:
	rm -f $(OUTPUT)
