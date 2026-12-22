import { Observable } from 'rxjs';

/**
 * The newest question of each kind a store asks (the albums, the alarms of the player …): an answer counts only while
 * its question is the newest of its kind, a failure too. A request on its way is never cancelled — the browser would
 * abort it, and an interrupted read of the database is what the server must avoid —; its late answer ends silently.
 * What a question depends on (filter, player, plugin) is part of it: a new question with another player drops the
 * answers for the old one without a comparison of its own.
 */
export class Latest<K extends string> {
  private readonly newest = new Map<K, number>();

  /** the answers of source as the newest question of its kind: from now on those of older ones are dropped */
  ask<T>(kind: K, source: Observable<T>): Observable<T> {
    const ticket = this.next(kind);
    const current = () => this.newest.get(kind) === ticket;
    return new Observable<T>(subscriber => source.subscribe({
      next: value => {
        if (current()) subscriber.next(value);
      },
      error: (err: unknown) => {
        if (current()) subscriber.error(err);
        else subscriber.complete();
      },
      complete: () => subscriber.complete()
    }));
  }

  /** no question of these kinds (none given: of any kind) is open any more: their answers on the way are dropped */
  drop(...kinds: K[]): void {
    for (const kind of kinds.length ? kinds : [...this.newest.keys()]) this.next(kind);
  }

  private next(kind: K): number {
    const ticket = (this.newest.get(kind) ?? 0) + 1;
    this.newest.set(kind, ticket);
    return ticket;
  }
}
