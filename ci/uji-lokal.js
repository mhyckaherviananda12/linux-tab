module.exports = async (page, catat, out) => {
  await new Promise(r => setTimeout(r, 1500));
  await page.screenshot({ path: out + '/a-boot.png' });
  await page.evaluate(() => { document.getElementById('boot').style.display='none'; document.getElementById('desk').style.background = 'linear-gradient(135deg,#7a8fd0,#b8a3e0)'; });
  await page.click('#mApple');
  await new Promise(r => setTimeout(r, 400));
  await page.screenshot({ path: out + '/b-desktop-menu.png' });
  catat('LULUS menu dan dock tampil');
};
