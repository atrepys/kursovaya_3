#!/bin/sh
cd "$(dirname "$0")" || exit 1
exec java --module-path "./javafx/linux" --add-modules javafx.controls,javafx.web -jar ElibraryAnalyzer.jar "$@"
