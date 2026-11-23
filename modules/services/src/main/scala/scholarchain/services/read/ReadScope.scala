package scholarchain.services.read

import scholarchain.core.ids.{ExportHashFields, IdHash}
import scholarchain.services.http.{ApiError, Caller}

private[read] object ReadScope:
  def owner(caller: Caller): Either[ApiError, String] =
    def valid(text: String): Boolean =
      text != null && text.length <= 1024 && !text.isBlank && ExportHashFields.valid(text)
    if caller == null || !valid(caller.subject) || !valid(caller.tenant) then
      Left(ApiError.Unauthorized)
    else
      Right(
        IdHash.digest(
          "scholarchain/read-owner/v1",
          Seq(IdHash.sha256Hex(caller.tenant), IdHash.sha256Hex(caller.subject))
        )
      )
