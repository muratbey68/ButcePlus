package com.my.butceyonetimi

import org.simpleframework.xml.Attribute
import org.simpleframework.xml.Element
import org.simpleframework.xml.ElementList
import org.simpleframework.xml.Root

@Root(name = "Tarih_Date", strict = false)
data class TcmbResponse @JvmOverloads constructor(
    @field:ElementList(inline = true, entry = "Currency")
    var currencyList: List<Currency>? = null
)

@Root(name = "Currency", strict = false)
data class Currency @JvmOverloads constructor(
    @field:Attribute(name = "CurrencyCode", required = false)
    var currencyCode: String? = null,

    @field:Attribute(name = "Kod", required = false)
    var kod: String? = null,

    @field:Element(name = "ForexSelling", required = false)
    var forexSelling: String? = null,

    @field:Element(name = "ForexBuying", required = false)
    var forexBuying: String? = null,

    @field:Element(name = "BanknoteSelling", required = false)
    var banknoteSelling: String? = null,

    @field:Element(name = "BanknoteBuying", required = false)
    var banknoteBuying: String? = null,

    @field:Element(name = "Isim", required = false)
    var isim: String? = null,

    @field:Element(name = "CrossRateUSD", required = false)
    var crossRateUSD: String? = null,

    @field:Element(name = "CrossRateOther", required = false)
    var crossRateOther: String? = null
)
