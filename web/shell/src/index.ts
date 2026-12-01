// Module Federation needs an async boundary: the shared modules (react, redux...) are negotiated
// with the remotes before any code that imports them runs. Importing bootstrap dynamically
// creates that boundary. Without it you get "Shared module is not available for eager consumption".
import('./bootstrap');
