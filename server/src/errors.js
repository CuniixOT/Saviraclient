// An error whose message the player may see (German), with its HTTP status.
class UserError extends Error {
  constructor(message, status = 400) { super(message); this.status = status; }
}
module.exports = { UserError };
