import { useEffect, useReducer } from "react";
import { Engine } from "./engine";

/** One simulation for the whole site: a job sent from the console also shows up in the diagram. */
export const engine = new Engine();

/** Advances the simulation while the component is on screen and redraws it. */
export function useEngine(onFrame?: () => void): Engine {
  const [, redraw] = useReducer((count: number) => count + 1, 0);
  useEffect(() => {
    let last = performance.now();
    let frame = requestAnimationFrame(function loop(time) {
      // A hidden tab gets no frames, so skip the gap instead of replaying it.
      engine.step(Math.min(time - last, 250));
      last = time;
      onFrame?.();
      redraw();
      frame = requestAnimationFrame(loop);
    });
    return () => cancelAnimationFrame(frame);
  }, [onFrame]);
  return engine;
}
