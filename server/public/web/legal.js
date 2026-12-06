// Small touches for the information pages. Nothing here is required to read
// them: without it the bar simply has no hairline and the contents no highlight.
(function () {
  var nav = document.getElementById("nav");
  function onScroll() { nav.classList.toggle("stuck", window.scrollY > 4); }
  window.addEventListener("scroll", onScroll, { passive: true });
  onScroll();

  var links = Array.prototype.slice.call(document.querySelectorAll(".toc a"));
  if (!links.length || !window.IntersectionObserver) return;
  var byId = {};
  links.forEach(function (a) { byId[a.getAttribute("href").slice(1)] = a; });
  var seen = new IntersectionObserver(function (entries) {
    entries.forEach(function (e) {
      if (!e.isIntersecting) return;
      links.forEach(function (a) { a.classList.remove("on"); });
      byId[e.target.id].classList.add("on");
    });
  }, { rootMargin: "-76px 0px -70% 0px" });
  Object.keys(byId).forEach(function (id) { seen.observe(document.getElementById(id)); });
})();
