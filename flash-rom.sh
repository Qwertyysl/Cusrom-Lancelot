#!/usr/bin/env bash
cd "$(dirname "$0")/tools" && exec python3 lancelot_tool.py flash-rom "$@"
