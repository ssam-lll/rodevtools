"use client";

import { useCallback, useMemo, useSyncExternalStore } from "react";
import type { HistoryItem } from "@/types/universe";

const STORAGE_KEY = "xray_search_history";
const HISTORY_CHANGE_EVENT = "xray-history-change";

function subscribeToHistory(callback: () => void) {
  window.addEventListener("storage", callback);
  window.addEventListener(HISTORY_CHANGE_EVENT, callback);
  return () => {
    window.removeEventListener("storage", callback);
    window.removeEventListener(HISTORY_CHANGE_EVENT, callback);
  };
}

function getRawHistorySnapshot(): string | null {
  return localStorage.getItem(STORAGE_KEY);
}

function getServerHistorySnapshot(): string | null {
  return null;
}

function parseHistory(raw: string | null): HistoryItem[] {
  if (!raw) return [];

  try {
    const parsed: unknown = JSON.parse(raw);
    if (Array.isArray(parsed)) {
      return parsed
        .map((item: unknown): HistoryItem | null => {
          if (typeof item === "string") return { id: item, name: item };
          if (typeof item === "object" && item !== null && "id" in item) {
            const record = item as { id: unknown; name?: unknown };
            if (record.id !== undefined && record.id !== null && record.id !== "") {
              const idStr = String(record.id);
              const nameStr =
                typeof record.name === "string" && record.name.length > 0
                  ? record.name
                  : idStr;
              return { id: idStr, name: nameStr };
            }
          }
          return null;
        })
        .filter((item): item is HistoryItem => item !== null);
    }
  } catch (e) {
    console.error("Error parsing history:", e);
  }

  return [];
}

export function useSearchHistory() {
  const rawHistory = useSyncExternalStore(
    subscribeToHistory,
    getRawHistorySnapshot,
    getServerHistorySnapshot
  );

  const history = useMemo(() => parseHistory(rawHistory), [rawHistory]);

  const addToHistory = useCallback((item: { id: string | number; name?: string }) => {
    const idStr = String(item.id);
    const nameStr = item.name || idStr;
    const prev = parseHistory(localStorage.getItem(STORAGE_KEY));
    const filtered = prev.filter((h) => h.id !== idStr);
    const updated = [{ id: idStr, name: nameStr }, ...filtered].slice(0, 5);
    localStorage.setItem(STORAGE_KEY, JSON.stringify(updated));
    window.dispatchEvent(new Event(HISTORY_CHANGE_EVENT));
  }, []);

  const clearHistory = useCallback(() => {
    localStorage.removeItem(STORAGE_KEY);
    window.dispatchEvent(new Event(HISTORY_CHANGE_EVENT));
  }, []);

  return { history, addToHistory, clearHistory };
}
