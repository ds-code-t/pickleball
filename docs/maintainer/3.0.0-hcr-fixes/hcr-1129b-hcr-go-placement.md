# HCR-29 viewport fixture

The r2 consumer retest required moving Go by hand. The shared M0 markup put Go in the normal document flow, which kept its position when the viewport narrowed.

The M0 button now sits 10% from the viewport's right edge. The helper extracts the same markup for generated runs. Go keeps its ID, label and click handler. The catalog records the placement rectangle before and after the viewport change.

The existing launcher process test checks the generated Go markup and its viewport-relative CSS. The new assertion failed on the original fixture.

For the headed check, serve the generated site, label Go at the S0 viewport size, and follow HCR-29. Compare the two placement rectangles and check that the label stays on Go.
