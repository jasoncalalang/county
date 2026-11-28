export function hasStatus(error: unknown, ...statuses: number[]): boolean {
  void error;
  void statuses;
  return false;
}

export function fieldErrors(error: unknown): Record<string, string> | null {
  void error;
  return null;
}
